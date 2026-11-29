# Image du serveur de Tayef web (ticket #174). Construite depuis la racine du dépôt, car le serveur compile ../shared et
# le script Gradle est à la racine :
#     docker build -f server/Dockerfile .          (ou : cd deploy && docker compose build)
# Le contexte est limité par .dockerignore (liste blanche : gradlew, gradle/wrapper, shared, server).

# --- Compilation (JDK complet, jeté ensuite) ---
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY gradlew ./
COPY gradle/wrapper gradle/wrapper
COPY shared shared
COPY server server
RUN bash ./gradlew -p server installDist --no-daemon --console=plain

# --- Exécution (JRE seulement, utilisateur sans droits) ---
FROM eclipse-temurin:21-jre
# Cache des images réduites (#168) : le dossier existe dans l'image et appartient à tayef, pour qu'un volume nommé monté
# dessus soit créé avec les mêmes droits (sinon il serait au nom de root, et le cache inutilisable).
RUN useradd --system --uid 10001 --no-create-home --shell /usr/sbin/nologin tayef \
    && mkdir -p /var/cache/tayef-images && chown tayef /var/cache/tayef-images
COPY --from=build /src/server/build/install/tayef-server /opt/tayef
USER tayef
EXPOSE 8080
# La machine virtuelle Java prend au plus la moitié de la mémoire laissée au conteneur.
ENV JAVA_OPTS="-XX:MaxRAMPercentage=50"
HEALTHCHECK --interval=30s --timeout=5s --start-period=60s --retries=3 \
    CMD curl -fsS -o /dev/null http://127.0.0.1:8080/api/health || exit 1
ENTRYPOINT ["/opt/tayef/bin/tayef-server"]
