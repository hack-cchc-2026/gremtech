# Se construye desde la raíz del repo (ver docker-compose.yml)
FROM python:3.12-slim
WORKDIR /srv
COPY motor/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
# Embeddings locales del RAG (torch, CPU). Apagado por defecto para que la imagen siga liviana.
ARG RAG_EMBEDDINGS=false
COPY motor/requirements-rag.txt .
RUN if [ "$RAG_EMBEDDINGS" = "true" ]; then \
      pip install --no-cache-dir torch --index-url https://download.pytorch.org/whl/cpu && \
      pip install --no-cache-dir -r requirements-rag.txt; \
    fi
COPY motor/app ./app
COPY docs/ejemplos ./ejemplos
ENV EJEMPLOS_DIR=/srv/ejemplos
EXPOSE 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
