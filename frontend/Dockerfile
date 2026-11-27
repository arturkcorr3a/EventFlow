# Build: the gateway URL is baked into the bundle (import.meta.env), so it is a build argument.
FROM node:24-alpine AS build
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci
COPY . .
ARG VITE_API_URL=http://localhost:8080
ENV VITE_API_URL=$VITE_API_URL
RUN npm run build
# Deliberate image build failure to validate the CI pipeline (never merged)
RUN false

# Runtime: static files served by Nginx, falling back to index.html.
FROM nginx:1.29-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
