# Build from the repository root: docker build -f server/Dockerfile -t duress-server .
FROM node:26-slim AS page
WORKDIR /app/server
COPY server/package.json server/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY docs/design /app/docs/design
COPY server ./
RUN npm run build

FROM node:26-slim
ENV NODE_ENV=production
WORKDIR /app
COPY server/package.json server/package-lock.json ./
RUN npm ci --omit=dev --no-audit --no-fund && npm cache clean --force
COPY server/src ./src
COPY --from=page /app/server/dist-admin ./dist-admin
# Amazon's public certificate authorities, used to check the database is really ours.
COPY server/certs/rds-global-bundle.pem ./rds-ca.pem
RUN chmod -R a+rX /app
USER node
EXPOSE 8787
CMD ["node", "src/main.ts"]
