# Docrefinery api 映像（Zeabur 直接部署用）。
# 第一階段以 Maven 建置整個多模組專案（略過測試），第二階段只放 api 的可執行 jar 與行業 profiles。
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY . .
RUN mvn -B -q -DskipTests -pl api -am clean package

FROM eclipse-temurin:21-jre
WORKDIR /app
# api 的 Spring Boot 可執行 jar
COPY --from=build /src/api/target/docrefinery-api-*.jar /app/app.jar
# 行業 Profile YAML；docrefinery.profiles.dir 空白時會找 ./profiles
COPY profiles /app/profiles
EXPOSE 8090
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "/app/app.jar"]
