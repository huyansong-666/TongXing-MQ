# 知光社区应用镜像
# 先把 minimq-client 安装到本地仓库，再构建 zhiguang-app。
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY minimq ./minimq
RUN mvn -B -ntp -f minimq/pom.xml install -DskipTests
COPY zhiguang-app/pom.xml ./zhiguang-app/pom.xml
COPY db/outing.sql ./db/outing.sql
COPY zhiguang-app/src ./zhiguang-app/src
RUN mvn -B -ntp -f zhiguang-app/pom.xml package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/zhiguang-app/target/zhiguang-1.0-SNAPSHOT.jar /app/app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
