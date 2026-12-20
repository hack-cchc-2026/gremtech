# Versión publicada: la web compilada y el backend en un solo servicio (mismo dominio para la API,
# el WebSocket y el video). Se construye desde la raíz del repo; ver deploy/railway/README.md.

FROM node:22-alpine AS web
WORKDIR /src/web
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY web/ ./
COPY docs /src/docs
# Las dos cámaras llegan por el backend; casco es una cámara en vivo y altura un video real grabado.
ARG GREMTECH_CENSORED_EMPRESA=EMP-01
ARG GREMTECH_AREA_CENSORED_EMPRESA=EMP-01
ARG GREMTECH_CENSORED_STREAM_KIND=camera
ARG GREMTECH_AREA_CENSORED_STREAM_KIND=recorded
ENV GREMTECH_VIDEO_EN_BACKEND=1 \
    GREMTECH_CENSORED_EMPRESA=$GREMTECH_CENSORED_EMPRESA \
    GREMTECH_AREA_CENSORED_EMPRESA=$GREMTECH_AREA_CENSORED_EMPRESA \
    GREMTECH_CENSORED_STREAM_KIND=$GREMTECH_CENSORED_STREAM_KIND \
    GREMTECH_AREA_CENSORED_STREAM_KIND=$GREMTECH_AREA_CENSORED_STREAM_KIND
RUN npm run build

FROM eclipse-temurin:25-jdk AS build
WORKDIR /workspace/backend
COPY backend/.mvn .mvn
COPY backend/mvnw backend/pom.xml ./
RUN chmod +x mvnw && ./mvnw dependency:go-offline -B
COPY backend/src src
RUN ./mvnw package -DskipTests -B

FROM eclipse-temurin:25-jre
WORKDIR /app
COPY --from=build /workspace/backend/target/*.jar app.jar
COPY docs /app/docs
COPY --from=web /src/web/dist /app/web
ENV DOCS_DIR=/app/docs \
    WEB_DIR=/app/web
EXPOSE 8080
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
