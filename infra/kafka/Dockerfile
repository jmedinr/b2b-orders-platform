# One-shot topic provisioning image. Same Kafka version as the broker, so the CLI matches the server.
ARG KAFKA_VERSION=4.3.2
FROM apache/kafka:${KAFKA_VERSION}
COPY --chmod=0555 create-topics.sh /scripts/create-topics.sh
ENTRYPOINT ["/bin/sh", "/scripts/create-topics.sh"]
