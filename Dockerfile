FROM --platform=$BUILDPLATFORM node:24-bookworm-slim AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --ignore-scripts --no-audit --no-fund
COPY . .
RUN npm run build
RUN install -d -m 0700 -o node -g node /state/data /backups

FROM node:24-bookworm-slim
WORKDIR /app
ENV NODE_ENV=production HOST=0.0.0.0 PORT=9182 DATA_DIR=/state/data
# Seed new volumes and mountpoints from the build stage so cross-builds need no emulation.
COPY --from=build /state /state
COPY --from=build /backups /backups
COPY --from=build /app/dist ./dist
COPY --from=build /app/server ./server
COPY --from=build /app/shared ./shared
COPY --from=build /app/package.json ./package.json
COPY --from=build /app/node_modules/qr ./node_modules/qr
COPY --from=build /app/node_modules/@block65 ./node_modules/@block65
COPY --from=build /app/node_modules/uint8array-extras ./node_modules/uint8array-extras
USER node
EXPOSE 9182
HEALTHCHECK --interval=30s --timeout=5s --start-period=5s CMD ["node", "-e", "fetch('http://127.0.0.1:'+process.env.PORT+'/api/status').then(r => process.exit(r.ok ? 0 : 1), () => process.exit(1))"]
CMD ["node", "server/index.ts"]
