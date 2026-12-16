FROM --platform=$BUILDPLATFORM node:24-bookworm-slim AS builder
WORKDIR /build
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY tsconfig.json vite.config.ts ./
COPY src ./src
COPY subscription ./subscription
RUN npm run build:subscription

FROM remnawave/subscription-page:8.0.1
COPY --from=builder /build/subscription/dist/ /opt/app/frontend/
