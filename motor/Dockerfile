# Se construye desde la raíz del repo (ver docker-compose.yml)
FROM python:3.12-slim
WORKDIR /srv
COPY motor/requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt
COPY motor/app ./app
COPY docs/ejemplos ./ejemplos
ENV EJEMPLOS_DIR=/srv/ejemplos
EXPOSE 8000
CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
