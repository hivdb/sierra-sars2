# The WAR is architecture-independent, so all build stages run natively on the
# build machine ($BUILDPLATFORM). Only the runtime image is per-platform, which
# keeps multi-platform releases from running Gradle under emulation.
FROM --platform=$BUILDPLATFORM hivdb/tomcat-with-postalign:latest AS test-tools

# Stage 1: Cache Gradle dependencies
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk-noble AS dependencies-installer
COPY gradlew build.gradle settings.gradle /sierra/
COPY gradle/wrapper/gradle-wrapper.jar gradle/wrapper/gradle-wrapper.properties /sierra/gradle/wrapper/
COPY sierra-core/build.gradle /sierra/sierra-core/build.gradle
COPY sierra-graphql/build.gradle /sierra/sierra-graphql/build.gradle
COPY asi_interpreter/build.gradle /sierra/asi_interpreter/build.gradle
WORKDIR /sierra
RUN /sierra/gradlew dependencies

# Stage 2: Build Sierra-SARS2 WAR (postalign + minimap2 pulled from base image for tests)
FROM --platform=$BUILDPLATFORM eclipse-temurin:25-jdk-noble AS builder
COPY --from=dependencies-installer /sierra/ /sierra/
COPY --from=dependencies-installer /root/ /root/
COPY --from=test-tools /usr/local/bin/python3.11 /usr/local/bin/python3.11
COPY --from=test-tools /usr/local/lib/python3.11 /usr/local/lib/python3.11
COPY --from=test-tools /usr/local/lib/libpython3.11.so.1.0 /usr/local/lib/
RUN ldconfig
COPY --from=test-tools /usr/local/bin/postalign /usr/local/bin/postalign
COPY --from=test-tools /usr/local/bin/minimap2 /usr/local/bin/minimap2
WORKDIR /sierra
COPY sierra-core /sierra/sierra-core
COPY sierra-graphql /sierra/sierra-graphql
COPY asi_interpreter /sierra/asi_interpreter
COPY src /sierra/src
RUN /sierra/gradlew assemble
RUN mv build/libs/Sierra-SARS2-*.war build/libs/Sierra-SARS2.war 2>/dev/null

# Stage 3: Runtime image
FROM hivdb/tomcat-with-postalign:latest
ENV CATALINA_OPTS="-Xms1024M -Xmx6144M -XX:+UseG1GC -XX:MaxHeapFreeRatio=30 -XX:MinHeapFreeRatio=10"
COPY --from=builder /sierra/build/libs/Sierra-SARS2.war /usr/share/tomcat/webapps
