FROM node:22-alpine AS frontend-build

WORKDIR /workspace/frontend
ENV NODE_OPTIONS="--max-old-space-size=512"
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend/ ./
RUN npm run build

FROM maven:3.9.9-eclipse-temurin-17 AS backend-build

WORKDIR /workspace
ENV MAVEN_OPTS="-Xmx256m"
COPY pom.xml ./
RUN mvn -B -DskipTests dependency:go-offline
COPY src ./src
COPY --from=frontend-build /workspace/frontend/dist ./src/main/resources/static
RUN mvn -B -DskipTests package

FROM eclipse-temurin:17-jre-alpine

WORKDIR /app
RUN addgroup -S lightbox && adduser -S lightbox -G lightbox
RUN mkdir -p /app/uploads && chown -R lightbox:lightbox /app/uploads
COPY --from=backend-build /workspace/target/lightbox-0.0.1-SNAPSHOT.jar /app/lightbox.jar

USER lightbox
EXPOSE 8088

ENV JAVA_OPTS="-Xms96m -Xmx256m -Xss512k -XX:MaxMetaspaceSize=128m -XX:ReservedCodeCacheSize=64m -XX:+UseSerialGC -XX:+ExitOnOutOfMemoryError"

ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -jar /app/lightbox.jar"]
