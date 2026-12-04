# QA end-to-end regression suite (Playwright Test, API testing only: no browser is installed). The build context is
# the REPOSITORY ROOT (the image carries the contracts it validates against); the root .dockerignore is an allowlist
# that keeps everything else out of the context, secrets included. It is a plain .dockerignore (not
# Dockerfile.dockerignore) so it also applies without BuildKit.
ARG NODE_IMAGE=node:22.23.5-alpine

FROM ${NODE_IMAGE}
ENV NODE_ENV=test \
    CONTRACTS_DIR=/contracts \
    E2E_REPORT_DIR=/report \
    PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1
WORKDIR /app
COPY --chown=node:node e2e/package.json e2e/package-lock.json ./
# Runtime test dependencies only (lint tooling stays out of the image); no install scripts of third-party packages.
RUN npm ci --omit=dev --ignore-scripts --no-audit --no-fund && npm cache clean --force
COPY --chown=node:node e2e/tsconfig.json e2e/tsconfig.load.json e2e/playwright.config.ts ./
COPY --chown=node:node e2e/src ./src
COPY contracts/openapi /contracts/openapi
COPY contracts/events /contracts/events
COPY contracts/examples /contracts/examples
# Unprivileged user shipped with the official image. /report is where ./run.sh e2e mounts the HTML report and traces.
RUN mkdir /report dist && chown node:node /report dist
USER node
# The load test (./run.sh load) is plain Node: compile it once at build time, the runtime filesystem is read-only.
RUN node_modules/.bin/tsc -p tsconfig.load.json
# Exec form, no npm wrapper: Playwright receives signals directly and its exit code is the container's.
CMD ["node_modules/.bin/playwright", "test"]
