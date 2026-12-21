package com.tongji.knowpost.service;

import java.text.Normalizer;
import java.util.List;
import java.util.StringJoiner;

/**
 * 知文摘要（description）兜底生成器。
 *
 * <p>本项目的摘要不调用任何大模型（生成式能力已整体移除），规则如下：</p>
 * <ol>
 *   <li>用户填写了摘要 → 规范化后截断到 50 个字；</li>
 *   <li>用户没填 → 用「标题 + 标签」拼一段可读文本再截断到 50 个字；</li>
 *   <li>标题也没有 → 返回 {@code null}，由数据库存空，前端按「暂无摘要」展示。</li>
 * </ol>
 *
 * <p>为什么不用正文前 50 字：正文以文件形式存放在对象存储（OSS），
 * 服务端在发布链路上只持有 objectKey / etag / sha256，不认识正文内容。
 * 为了不引入一次额外的对象存储下载（发布链路会因此多一次外部 IO 和失败点），
 * 这里退化为标题 + 标签。真正的正文摘要留给用户在编辑器里自己写。</p>
 */
public final class DescriptionResolver {

    /** 与 know_posts.description 的 varchar(50) 对齐。 */
    public static final int MAX_LENGTH = 50;

    private DescriptionResolver() {
    }

    /**
     * 解析最终写入数据库的摘要。
     *
     * @param provided 用户输入的摘要，可为空
     * @param title    标题，可为空
     * @param tags     标签列表，可为空
     * @return 不超过 50 个字的摘要；完全无素材时返回 null
     */
    public static String resolve(String provided, String title, List<String> tags) {
        String text = normalize(provided);
        if (!text.isEmpty()) {
            return truncate(text, MAX_LENGTH);
        }

        StringJoiner joiner = new StringJoiner(" ");
        String t = normalize(title);
        if (!t.isEmpty()) {
            joiner.add(t);
        }
        if (tags != null) {
            for (String tag : tags) {
                String g = normalize(tag);
                if (!g.isEmpty()) {
                    joiner.add("#" + g);
                }
            }
        }
        String fallback = normalize(joiner.toString());
        return fallback.isEmpty() ? null : truncate(fallback, MAX_LENGTH);
    }

    /** 去掉换行、压缩空白、去首尾引号与结尾标点。 */
    private static String normalize(String text) {
        if (text == null) {
            return "";
        }
        // 用 NFC 而不是 NFKC：NFKC 会把全角标点（，。：）压成半角，中文摘要里看起来像排版错误
        String t = Normalizer.normalize(text, Normalizer.Form.NFC)
                .replaceAll("\\r\\n|\\r|\\n", " ")
                .replaceAll("\\s+", " ")
                .trim();
        t = t.replaceAll("^[\"'“”‘’]+|[\"'“”‘’]+$", "");
        return t.replaceAll("[。!！?？；;、]+$", "").trim();
    }

    /** 按 code point 截断，避免把 emoji / 生僻字截成半个字符。 */
    private static String truncate(String text, int limit) {
        if (text.codePointCount(0, text.length()) <= limit) {
            return text;
        }
        StringBuilder sb = new StringBuilder();
        int i = 0;
        int added = 0;
        while (i < text.length() && added < limit) {
            int cp = text.codePointAt(i);
            sb.appendCodePoint(cp);
            i += Character.charCount(cp);
            added++;
        }
        return sb.toString();
    }
}
