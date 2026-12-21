FROM node:22-alpine AS bundle
WORKDIR /frontend
COPY tongxing-web/package*.json ./
RUN npm ci --no-audit --no-fund
COPY tongxing-web/ ./
RUN npm run build
FROM nginx:1.28-alpine
COPY --from=bundle /frontend/dist /usr/share/nginx/html
COPY docker/tongxing.conf /etc/nginx/conf.d/default.conf
