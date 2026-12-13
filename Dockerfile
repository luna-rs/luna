FROM eclipse-temurin:21-jdk

WORKDIR /opt/luna

COPY . .

RUN chmod +x ./gradlew

RUN ./gradlew --no-daemon tasks

ENV JAVA_TOOL_OPTIONS="-Xms512m -Xmx2g"

EXPOSE 43594/tcp

CMD ["./gradlew", "--no-daemon", "run"]
