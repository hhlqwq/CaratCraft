ARG BASE_LIBRARY=m.daocloud.io/docker.io/library
ARG PYTHON_LIBRARY=m.daocloud.io/docker.io/library
FROM ${BASE_LIBRARY}/docker:27.5.1-cli AS dockercli
FROM ${PYTHON_LIBRARY}/python:3.13.11-slim-bookworm
# 只更换 Debian 下载地址, 保留发行版签名校验, 每轮使用独立的索引.
RUN set -eu; \
    sources=/etc/apt/sources.list.d/debian.sources; \
    cp "$sources" /tmp/debian.sources; \
    for mirror in https://mirrors.aliyun.com https://mirrors.tuna.tsinghua.edu.cn https://deb.debian.org; do \
        echo "正在下载安装组件 $mirror"; \
        sed "s|http://deb.debian.org|$mirror|g" /tmp/debian.sources > "$sources"; \
        rm -rf /var/lib/apt/lists/*; \
        if apt-get -o Acquire::Retries=2 -o Acquire::https::Timeout=20 -o APT::Update::Error-Mode=any update \
            && apt-get -o Acquire::Retries=2 -o Acquire::https::Timeout=20 install -y --no-install-recommends openssl ca-certificates; then \
            mv /tmp/debian.sources "$sources"; rm -rf /var/lib/apt/lists/*; exit 0; \
        fi; \
    done; echo "安装组件下载失败，请稍后再次双击安装程序。" >&2; exit 1
COPY --from=dockercli /usr/local/bin/docker /usr/local/bin/docker
COPY --from=dockercli /usr/local/libexec/docker/cli-plugins/docker-compose /usr/local/libexec/docker/cli-plugins/docker-compose
WORKDIR /app
COPY deploy/maintenance/ /app/
COPY deploy/tools/migrations.sh /app/migrations.sh
COPY release.json /app/release.json
COPY deploy/deployment-contract.json /app/deployment-contract.json
COPY legal/ /app/legal/
ARG BUILD_VERSION=0.1.0
LABEL org.opencontainers.image.version=${BUILD_VERSION}
ARG BUILD_REVISION=workspace
ARG BUILD_GIT_SHA=archive
LABEL io.caratcraft.source-digest=${BUILD_REVISION} org.opencontainers.image.revision=${BUILD_GIT_SHA}
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
CMD ["python", "/app/server.py"]
