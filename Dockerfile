FROM eclipse-temurin:17-jre
WORKDIR /app
COPY target/catalog-service-0.1.0-SNAPSHOT.jar /app/catalog-service.jar
USER 10001:10001
ENTRYPOINT ["java", "-jar", "/app/catalog-service.jar"]
