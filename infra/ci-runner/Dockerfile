# Ephemeral self-hosted runner that ONLY runs the deploy job (ADR-004).
# Based on the official image; adds the Docker Compose plugin (checksum-verified) and removes passwordless sudo.
ARG RUNNER_IMAGE=ghcr.io/actions/actions-runner:2.338.2
FROM ${RUNNER_IMAGE}

ARG COMPOSE_VERSION=v5.8.1
ARG COMPOSE_SHA256=cf2713394ca63900da5d00e0be12045634cea93a504e1ab2f2ae24eed7f2d359

USER root
# pipefail: the checksum pipe must fail the build if any part of it fails.
SHELL ["/bin/bash", "-o", "pipefail", "-c"]
RUN curl -fsSL -o /usr/local/lib/docker/cli-plugins/docker-compose \
      "https://github.com/docker/compose/releases/download/${COMPOSE_VERSION}/docker-compose-linux-x86_64" \
 && echo "${COMPOSE_SHA256}  /usr/local/lib/docker/cli-plugins/docker-compose" | sha256sum -c - \
 && chmod 0755 /usr/local/lib/docker/cli-plugins/docker-compose \
 # The deploy job never needs to become root inside the runner container.
 && gpasswd -d runner sudo \
 && rm -f /etc/sudoers.d/*

USER runner
# The JIT configuration (single-use, expires with the job) is passed as an argument by run-runner.sh.
ENTRYPOINT ["/home/runner/run.sh"]
