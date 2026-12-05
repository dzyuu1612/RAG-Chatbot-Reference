FROM node:22-alpine AS build

WORKDIR /app

COPY package.json package-lock.json ./
RUN npm ci
COPY . .
RUN npm run build

FROM nginx:1.30-alpine@sha256:0985e772fb9f729e6fa0980da05fca5d9c468e870eed43071545afa9d2e27d94
RUN apk upgrade --no-cache
COPY docker-entrypoint.d/15-configure-real-ip.sh /docker-entrypoint.d/15-configure-real-ip.sh
COPY docker-entrypoint.d/16-configure-edge-proxy-secret.sh /docker-entrypoint.d/16-configure-edge-proxy-secret.sh
RUN sed -i 's/\r$//' /docker-entrypoint.d/15-configure-real-ip.sh /docker-entrypoint.d/16-configure-edge-proxy-secret.sh \
    && chmod +x /docker-entrypoint.d/15-configure-real-ip.sh \
    && chmod +x /docker-entrypoint.d/16-configure-edge-proxy-secret.sh
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY security-headers.conf /etc/nginx/snippets/security-headers.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
