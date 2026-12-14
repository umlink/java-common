FROM node:22-alpine AS build
WORKDIR /app
COPY frontend/h5/package*.json ./
RUN npm ci
COPY frontend/h5/ ./
RUN npm run build

FROM nginx:1.28-alpine
ENV H5_ASSET_STORE=/var/lib/h5 H5_PROXY_FILE=/etc/nginx/h5-trusted-proxy.conf
RUN mkdir -p /var/lib/h5
ENV API_UPSTREAM=app:8080 PLATFORM_API_PREFIX=/api PLATFORM_API_MODULES_CHAT=chat PLATFORM_API_MODULES_USER=user
COPY --from=build /app/dist/ /usr/share/nginx/html/chat/
COPY --from=build /app/dist/index.html /etc/nginx/chat.html
COPY deploy/nginx/h5.conf.template /etc/nginx/templates/default.conf.template
COPY --chmod=755 deploy/nginx/15-h5-routes.sh /docker-entrypoint.d/
EXPOSE 80
