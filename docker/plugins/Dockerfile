# ghcr.io/azisabanetwork/junkgames: the plugins of the JunkGames server, and nothing else.
# Built and pushed by .github/workflows/release.yml. As an init container it puts them into /out, from where the
# itzg/minecraft-server image copies them to the server at every start; the server jar is a matter of its own image.
FROM busybox:1.37

ARG VERSION=local
ARG VCS_REF=unknown
LABEL org.opencontainers.image.title="JunkGames plugins" \
      org.opencontainers.image.source="https://github.com/AzisabaNetwork/JunkGamesCore" \
      org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.revision="${VCS_REF}"

COPY *.jar /plugins/
ENV JUNKGAMES_VERSION=${VERSION}
CMD ["sh", "-c", "echo \"JunkGames plugins $JUNKGAMES_VERSION\" && cp -v /plugins/*.jar /out/"]
