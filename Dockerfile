FROM eclipse-temurin:17-jdk AS build
WORKDIR /app
COPY server ./server
RUN bash ./server/build.sh

FROM eclipse-temurin:17-jre
WORKDIR /app
COPY --from=build /app/server/build/dist/thinkin-about-server.jar ./thinkin-about-server.jar
ENV PORT=8080
EXPOSE 8080
CMD ["java", "-jar", "thinkin-about-server.jar"]
