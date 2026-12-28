# 배포용 프론트 이미지. 만들고 켜는 법은 deploy/README.md
FROM node:26-slim AS build
WORKDIR /src
# package.json 의 packageManager 와 같은 판. Node 25 부터 corepack 이 없어 npm 으로 넣는다.
RUN npm install -g pnpm@12.21.0
COPY package.json pnpm-lock.yaml pnpm-workspace.yaml ./
RUN pnpm install --frozen-lockfile
COPY . .
# NEXT_PUBLIC_ 값은 빌드할 때 화면 코드에 박힌다. 비밀 값을 넣지 않는다.
# 백엔드 주소를 비우면 화면과 같은 주소의 /api/ 를 부른다. 줄을 지우면 http://localhost:8080 이 박힌다.
ENV NEXT_PUBLIC_API_BASE_URL=""
# 소셜 로그인의 Client ID. 안 넣으면 그 소셜 로그인만 쓸 수 없다.
ARG NEXT_PUBLIC_KAKAO_CLIENT_ID=""
ARG NEXT_PUBLIC_NAVER_CLIENT_ID=""
ARG NEXT_PUBLIC_GOOGLE_CLIENT_ID=""
RUN pnpm build

FROM node:26-slim
WORKDIR /app
ENV NODE_ENV=production HOSTNAME=0.0.0.0 PORT=3000
COPY --from=build --chown=node:node /src/.next/standalone ./
COPY --from=build --chown=node:node /src/.next/static ./.next/static
USER node
EXPOSE 3000
CMD ["node", "server.js"]
