FROM node:22-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
# Retries and a cache mount make a flaky network survivable: packages already downloaded are kept between attempts.
RUN --mount=type=cache,target=/root/.npm \
    npm config set fetch-retries 6 && npm config set fetch-retry-mintimeout 10000 && npm config set fetch-retry-maxtimeout 120000 \
    && npm ci --no-audit --no-fund
COPY . .
RUN npm test && npm run build

FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY proxy_params.conf security_headers.conf /etc/nginx/
COPY listen-http.conf /etc/nginx/listen.conf
COPY hsts-off.conf /etc/nginx/hsts.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
HEALTHCHECK --interval=15s --timeout=3s --retries=5 CMD wget -qO- http://127.0.0.1/healthz || exit 1
