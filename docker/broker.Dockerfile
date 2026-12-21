# MiniMQ Broker 镜像
# 只构建 minimq 子树，避免把社区前端/后端一起塞进构建上下文。
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /build
COPY minimq ./minimq
RUN mvn -B -ntp -f minimq/pom.xml package -DskipTests

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/minimq/minimq-broker/target/minimq-broker-1.0.0.jar /app/minimq-broker.jar
EXPOSE 18700
ENTRYPOINT ["java", "-jar", "/app/minimq-broker.jar"]
