
# Built from source with the repository root as the context:
# docker build -f ride-simulator/Dockerfile .
FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /build

# Copy the repository, including all Maven modules
COPY . .

# Build the simulator and its required modules
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -B -q -pl ride-simulator -am package -DskipTests -Djacoco.skip=true \
    && cp ride-simulator/target/ride-simulator-*.jar application.jar

# Runtime image
FROM eclipse-temurin:21-jdk-alpine
RUN addgroup -S ride && adduser -S ride -G ride
WORKDIR /app

COPY --from=build /build/application.jar ./application.jar

USER ride
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"

ENTRYPOINT ["java", "--add-modules=jdk.random", "-jar", "application.jar"]
