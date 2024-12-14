# Build context is the repository root: docker build -f backend/Dockerfile .
FROM maven:3.9.9-eclipse-temurin-21 AS build
WORKDIR /src
COPY pom.xml .
COPY plugin-api/pom.xml plugin-api/pom.xml
COPY backend/pom.xml backend/pom.xml
RUN mvn -q -B -pl backend -am dependency:go-offline
COPY plugin-api/src plugin-api/src
COPY backend/src backend/src
RUN mvn -q -B -pl backend -am -DskipTests package

FROM eclipse-temurin:21.0.5_11-jre
WORKDIR /app
# OCR for check images: the Tesseract engine and the English language data. Add more languages with
# tesseract-ocr-<code> packages (see the README). tess4j loads libtesseract through JNA by its plain name,
# and the Debian packages only ship the versioned files, so link them into /usr/local/lib.
RUN apt-get update \
    && apt-get install -y --no-install-recommends tesseract-ocr tesseract-ocr-eng libtesseract5 liblept5 \
    && rm -rf /var/lib/apt/lists/* \
    && ln -s "$(ls /usr/lib/*-linux-gnu/libtesseract.so.5 | head -n 1)" /usr/local/lib/libtesseract.so \
    && ln -s "$(ls /usr/lib/*-linux-gnu/liblept.so.5 | head -n 1)" /usr/local/lib/libleptonica.so \
    && ls /usr/share/tesseract-ocr/*/tessdata/eng.traineddata
ENV TESSDATA_PREFIX=/usr/share/tesseract-ocr/5/tessdata
COPY --from=build /src/backend/target/backend-*.jar app.jar
EXPOSE 8080
ENTRYPOINT ["java", "-Djna.library.path=/usr/local/lib", "-jar", "app.jar"]
