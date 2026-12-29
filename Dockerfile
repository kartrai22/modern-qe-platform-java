# Playwright Java + Maven container (Java 17 Jammy base)
FROM mcr.microsoft.com/playwright/java:v1.49.0-jammy

WORKDIR /app

COPY pom.xml .
RUN mvn -B -q dependency:go-offline

COPY src ./src

# Default: run all tests headless
CMD ["mvn", "-B", "test", "-Dheadless=true"]
