# DevLens dogrulama sandbox'i: onerilen duzeltmenin testleri burada calisir.
# Kurulum: docker build -t devlens-sandbox:1 sandbox
# Testler ag kapali, root olmayan kullaniciyla ve bellek/CPU/surec sinirlariyla calistirilir;
# sinirlar backend'in docker komutunda verilir (app.sandbox.*).
FROM python:3.12-slim

RUN pip install --no-cache-dir pytest==8.3.5 \
    && useradd --create-home --uid 10001 runner \
    && mkdir /work /deps \
    && chown runner /deps

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONPATH=/deps \
    PIP_DISABLE_PIP_VERSION_CHECK=1

USER runner
WORKDIR /work
