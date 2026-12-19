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

EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
