# tongxing应用镜像
# 先把 minimq-client 安装到本地仓库，再构建 tongxing-app。
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY minimq ./minimq
RUN mvn -B -ntp -f minimq/pom.xml install -DskipTests
COPY tongxing-app/pom.xml ./tongxing-app/pom.xml
COPY db/outing.sql ./db/outing.sql
COPY tongxing-app/src ./tongxing-app/src
RUN mvn -B -ntp -f tongxing-app/pom.xml package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/tongxing-app/target/zhiguang-1.0-SNAPSHOT.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
