# QA end-to-end suite. The build context is the REPOSITORY ROOT (the image carries the contracts it validates
# against); e2e/Dockerfile.dockerignore keeps everything else out of the context, secrets included.
ARG NODE_IMAGE=node:22.23.5-alpine

FROM ${NODE_IMAGE}
ENV NODE_ENV=test \
    CONTRACTS_DIR=/contracts
WORKDIR /app
COPY --chown=node:node e2e/package.json e2e/package-lock.json ./
RUN npm ci --no-audit --no-fund && npm cache clean --force
COPY --chown=node:node e2e/tsconfig.json ./
COPY --chown=node:node e2e/src ./src
COPY --chown=node:node contracts/openapi /contracts/openapi
# Unprivileged user shipped with the official image. The suite only reads files and talks HTTP.
USER node
# Exec form, no npm wrapper: jest receives signals directly and its exit code is the container's.
CMD ["node_modules/.bin/jest", "--runInBand"]
