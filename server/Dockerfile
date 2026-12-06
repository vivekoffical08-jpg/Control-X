FROM gradle:8.7-jdk17 AS build
WORKDIR /workspace
COPY server ./server
RUN printf 'pluginManagement { repositories { mavenCentral(); gradlePluginPortal() } }\ndependencyResolutionManagement { repositories { mavenCentral() } }\nrootProject.name = "ControlX"\ninclude(":server")\n' > settings.gradle.kts \
    && printf 'plugins { id("org.jetbrains.kotlin.jvm") version "2.0.21" apply false }\n' > build.gradle.kts \
    && gradle --no-daemon -Dorg.gradle.jvmargs="-Xmx768m" :server:installDist

FROM eclipse-temurin:17-jre
WORKDIR /app
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75.0 -Xms32m"
COPY --from=build /workspace/server/build/install/server /app
EXPOSE 8080
ENTRYPOINT ["/app/bin/server"]
