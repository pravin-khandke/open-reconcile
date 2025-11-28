# Build context is the frontend folder: docker build -f frontend/Dockerfile frontend
# Image tags are pinned to exact versions. Digests are not pinned.
FROM node:22.16.0 AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY index.html tsconfig.json vite.config.ts ./
COPY src src
RUN npm run build

FROM nginx:1.28.0
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
