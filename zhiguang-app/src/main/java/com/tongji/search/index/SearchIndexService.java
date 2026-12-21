package com.tongji.search.index;

import co.elastic.clients.elasticsearch.ElasticsearchClient;
import co.elastic.clients.elasticsearch.core.IndexRequest;
import co.elastic.clients.elasticsearch.core.IndexResponse;
import co.elastic.clients.elasticsearch._types.Refresh;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tongji.counter.service.CounterService;
import com.tongji.knowpost.mapper.KnowPostMapper;
import com.tongji.knowpost.model.KnowPostDetailRow;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.DependsOn;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;
import jakarta.annotation.PostConstruct;

import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 搜索索引写入服务：负责 upsert/软删 以及首次启动的索引回灌。
 *
 * <p>{@code @DependsOn("searchIndexInitializer")} 是必须的：本类的回灌逻辑在
 * {@code @PostConstruct} 里执行，第一步就是 {@code es.count(INDEX)}；
 * 而索引是由 {@link SearchIndexInitializer} 的 {@code @PostConstruct} 创建的。
 * 两个都是 {@code @PostConstruct} 时 Spring 的初始化顺序取决于 bean 扫描顺序，
 * 一旦本类先执行，count 就会抛 {@code index_not_found_exception}，
 * 回灌被 catch 掉只留一行 WARN，表现为「全新环境首次启动存量知文搜不到」。
 * 显式声明依赖后，索引一定先建好。</p>
 */
@Service
@RequiredArgsConstructor
@DependsOn("searchIndexInitializer")
public class SearchIndexService {
    private static final Logger log = LoggerFactory.getLogger(SearchIndexService.class);
    private static final String INDEX = SearchIndexInitializer.INDEX;

    private final ElasticsearchClient es;
    private final KnowPostMapper knowPostMapper;
    private final CounterService counterService;
    private final ObjectMapper objectMapper;
    private final RestTemplate http = new RestTemplate();

    private static final String BACKFILL_MARKER = "_public_backfill_complete";
    private boolean backfillComplete;
    private long backfillCursor;

    /** A partially populated index is resumed until every public post has been inspected. */
    @PostConstruct
    @Scheduled(initialDelay = 60000, fixedDelay = 60000)
    public synchronized void ensureBackfill() {
        if (backfillComplete) return;
        try {
            if (!es.exists(e -> e.index(INDEX).id(BACKFILL_MARKER)).value()) {
                while (true) {
                    List<Long> ids = knowPostMapper.listPublicIdsAfter(backfillCursor, 500);
                    if (ids.isEmpty()) break;
                    for (long id : ids) {
                        upsertKnowPost(id);
                        backfillCursor = id;
                    }
                }
                es.index(i -> i.index(INDEX).id(BACKFILL_MARKER).document(Map.of("status", "internal")));
            }
            backfillComplete = true;
        } catch (Exception e) {
            log.warn("Public search backfill will retry after post {}", backfillCursor, e);
        }
    }

    /**
     * upsert 内容文档：写入基础字段、计数与补全。使用 wait_for 刷新以保障“立即可搜”。
     */
    public void upsertKnowPost(long id) {
        try {
            KnowPostDetailRow row = knowPostMapper.findDetailById(id);
            if (row == null || !"published".equals(row.getStatus()) || !"public".equals(row.getVisible())) {
                softDeleteKnowPost(id);
                return;
            }
            Map<String, Object> doc = new HashMap<>();
            doc.put("content_id", row.getId());
            doc.put("content_type", row.getType());
            doc.put("title", row.getTitle());
            doc.put("description", row.getDescription());
            doc.put("author_id", row.getCreatorId());
            doc.put("author_avatar", row.getAuthorAvatar());
            doc.put("author_nickname", row.getAuthorNickname());
            doc.put("author_tag_json", row.getAuthorTagJson());
            if (row.getPublishTime() != null) {
                doc.put("publish_time", row.getPublishTime().toEpochMilli());
            }
            doc.put("status", row.getStatus());
            doc.put("tags", parseStringArray(row.getTags()));
            doc.put("img_urls", parseStringArray(row.getImgUrls()));
            if (row.getIsTop() != null) {
                doc.put("is_top", row.getIsTop());
            }

            // 正文优先拉取 contentUrl，失败则使用描述
            String body = fetchContentSafe(row.getContentUrl());
            if (body == null || body.isBlank()) {
                body = row.getDescription();
            }
            if (body != null) {
                // 正文本体是 Markdown。直接入库会让搜索结果摘要里冒出 "#"、"**"、"```"，
                // 所以先压成纯文本再索引（详情页仍然读 OSS 原文，渲染不受影响）。
                doc.put("body", truncate(toPlainText(body), 4000));
            }

            Map<String, Long> counts = counterService.getCounts("knowpost", String.valueOf(id), List.of("like","fav"));
            doc.put("like_count", counts.getOrDefault("like", 0L));
            doc.put("favorite_count", counts.getOrDefault("fav", 0L));
            doc.put("view_count", 0L);

            if (row.getTitle() != null && !row.getTitle().isBlank()) {
                doc.put("title_suggest", row.getTitle());
            }

            // 刷新策略：wait_for，保证写入后即刻可检索
            IndexRequest<Map<String, Object>> req = IndexRequest.of(b -> b
                    .index(INDEX)
                    .id(String.valueOf(id))
                    .document(doc)
                    .refresh(Refresh.WaitFor)
            );
            IndexResponse resp = es.index(req);
            log.info("Indexed post {} result={} version={}", id, resp.result(), resp.version());
        } catch (Exception e) {
            throw new IllegalStateException("Cannot update search document " + id, e);
        }
    }

    /**
     * 软删内容：仅更新 status=deleted，同一文档 ID 覆盖写入。
     */
    public void softDeleteKnowPost(long id) {
        try {
            Map<String, Object> doc = new HashMap<>();
            doc.put("content_id", id);
            doc.put("status", "deleted");
            IndexRequest<Map<String, Object>> req = IndexRequest.of(b -> b
                    .index(INDEX)
                    .id(String.valueOf(id))
                    .document(doc)
                    .refresh(Refresh.WaitFor)
            );
            es.index(req);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot update search document " + id, e);
        }
    }

    /**
     * 安全拉取正文内容：失败返回 null，不中断索引流程。
     */
    private String fetchContentSafe(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }

        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setAccept(List.of(MediaType.TEXT_HTML, MediaType.TEXT_PLAIN, MediaType.APPLICATION_JSON));
            ResponseEntity<byte[]> resp = http.exchange(url, HttpMethod.GET, new HttpEntity<>(headers), byte[].class);
            byte[] bytes = resp.getBody();
            if (bytes == null || bytes.length == 0) {
                return null;
            }
            MediaType contentType = resp.getHeaders().getContentType();
            Charset headerCharset = (contentType != null) ? contentType.getCharset() : null;
            Charset metaCharset = sniffHtmlCharset(bytes);
            Charset charset = pickCharset(bytes, headerCharset, metaCharset);
            return new String(bytes, charset);
        } catch (Exception e) {
            return null;
        }
    }

    private Charset pickCharset(byte[] bytes, Charset headerCharset, Charset metaCharset) {
        if (metaCharset != null) {
            return metaCharset;
        }
        if (headerCharset == null) {
            Charset utf8 = StandardCharsets.UTF_8;
            Charset gb18030 = Charset.forName("GB18030");
            return countReplacementChars(new String(bytes, utf8)) <= countReplacementChars(new String(bytes, gb18030)) ? utf8 : gb18030;
        }
        if (isLikelyWrongCharsetHeader(headerCharset)) {
            Charset utf8 = StandardCharsets.UTF_8;
            Charset gb18030 = Charset.forName("GB18030");
            int repUtf8 = countReplacementChars(new String(bytes, utf8));
            int repGb = countReplacementChars(new String(bytes, gb18030));
            int repHeader = countReplacementChars(new String(bytes, headerCharset));
            if (repUtf8 <= repGb && repUtf8 <= repHeader) return utf8;
            if (repGb <= repHeader) return gb18030;
        }
        return headerCharset;
    }

    private boolean isLikelyWrongCharsetHeader(Charset charset) {
        return StandardCharsets.ISO_8859_1.equals(charset) || StandardCharsets.US_ASCII.equals(charset);
    }

    private Charset sniffHtmlCharset(byte[] bytes) {
        int limit = Math.min(bytes.length, 8192);
        String head = new String(bytes, 0, limit, StandardCharsets.ISO_8859_1);
        Matcher m = Pattern.compile("charset\\s*=\\s*['\\\"]?([a-zA-Z0-9_\\-]+)", Pattern.CASE_INSENSITIVE).matcher(head);
        if (!m.find()) {
            return null;
        }
        String cs = m.group(1);
        if (cs == null || cs.isBlank()) {
            return null;
        }
        cs = cs.trim();
        if ("utf8".equalsIgnoreCase(cs)) {
            return StandardCharsets.UTF_8;
        }
        if ("gbk".equalsIgnoreCase(cs) || "gb2312".equalsIgnoreCase(cs) || "gb18030".equalsIgnoreCase(cs)) {
            return Charset.forName("GB18030");
        }
        try {
            return Charset.forName(cs);
        } catch (Exception e) {
            return null;
        }
    }

    private int countReplacementChars(String s) {
        if (s == null || s.isEmpty()) return 0;
        int cnt = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == '\uFFFD') cnt++;
        }
        return cnt;
    }

    /**
     * 截断字符串到最大长度。
     */
    private String truncate(String s, int max) {
        if (s == null) {
            return null;
        }

        return s.length() <= max ? s : s.substring(0, max);
    }

    /**
     * 把 Markdown 压成纯文本，只用于建索引（详情页仍然渲染原文）。
     *
     * <p>不做完整的 Markdown 解析，只处理会把符号带进搜索摘要的几种：代码围栏、
     * 标题井号、引用符号、强调星号、行内代码反引号、链接与图片语法。
     * 目的是让摘要读起来像正文，而不是像源码。</p>
     */
    private String toPlainText(String markdown) {
        if (markdown == null || markdown.isBlank()) {
            return "";
        }
        String text = markdown;
        // 代码围栏整段去掉（含 ```java / ```lua 这类语言标注）
        text = text.replaceAll("(?m)^\\s*```.*$", "");
        // 图片 ![alt](url) → alt；链接 [text](url) → text
        text = text.replaceAll("!\\[([^\\]]*)]\\([^)]*\\)", "$1");
        text = text.replaceAll("\\[([^\\]]*)]\\([^)]*\\)", "$1");
        // 行首标题 / 引用符号
        text = text.replaceAll("(?m)^\\s{0,3}#{1,6}\\s*", "");
        text = text.replaceAll("(?m)^\\s*>\\s?", "");
        // 列表符号与分隔线
        text = text.replaceAll("(?m)^\\s*[-*+]\\s+", "");
        text = text.replaceAll("(?m)^\\s*-{3,}\\s*$", "");
        // 强调与行内代码标记
        text = text.replace("**", "").replace("__", "").replace("`", "");
        // 压缩多余空白
        return text.replaceAll("[ \\t]+", " ").replaceAll("\\n{2,}", "\n").trim();
    }

    /**
     * 将 JSON 数组字符串解析为 List<String>；异常返回空列表。
     */
    private List<String> parseStringArray(String json) {
        if (json == null || json.isBlank()) {
            return Collections.emptyList();
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }
}
