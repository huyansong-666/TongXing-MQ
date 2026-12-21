# Elasticsearch + IK 中文分词
# 官方镜像不含 IK，搜索会退化成单字切分，所以这里在构建期装插件。
ARG ES_VERSION=8.15.3
FROM docker.elastic.co/elasticsearch/elasticsearch:${ES_VERSION}

ARG ES_VERSION
RUN set -eu; \
    for url in \
      "https://get.infini.cloud/elasticsearch/analysis-ik/${ES_VERSION}" \
      "https://release.infinilabs.com/analysis-ik/stable/elasticsearch-analysis-ik-${ES_VERSION}.zip"; do \
      if curl -fsSL --connect-timeout 15 --max-time 240 --retry 2 "$url" -o /tmp/ik.zip \
         && bin/elasticsearch-plugin install --batch file:///tmp/ik.zip; then \
        rm -f /tmp/ik.zip; exit 0; \
      fi; \
    done; \
    echo "IK plugin installation failed for Elasticsearch ${ES_VERSION}" >&2; exit 1
