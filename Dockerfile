FROM node:22-bookworm AS ui
WORKDIR /app
COPY package.json build.cjs ./
RUN npm install --no-audit --no-fund
COPY web ./web
COPY scripts ./scripts
RUN npm run build && node scripts/seed.mjs

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /app
COPY pom.xml .
COPY src ./src
COPY --from=ui /app/src/main/resources/static/ ./src/main/resources/static/
COPY --from=ui /app/data ./data
RUN mvn -B package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /app/target/genie-1.0.0.jar /app/genie.jar
COPY --from=ui --chown=10001:10001 /app/data /app/data
USER 10001
EXPOSE 8080
ENTRYPOINT ["java","-jar","genie.jar"]
