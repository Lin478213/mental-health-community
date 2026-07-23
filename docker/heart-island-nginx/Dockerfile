ARG NODE_BUILD_IMAGE=m.daocloud.io/docker.io/library/node:22-alpine
ARG NGINX_IMAGE=nginx:1.27-alpine

FROM ${NODE_BUILD_IMAGE} AS frontend-build

WORKDIR /frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci
COPY frontend ./
RUN npm run build

FROM ${NGINX_IMAGE}

COPY --from=frontend-build /frontend/dist /usr/share/nginx/html
