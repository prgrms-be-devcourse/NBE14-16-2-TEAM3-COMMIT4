# 서버 배포

오라클 서버(ARM) 한 대에 화면, 백엔드, MySQL, Redis를 도커로 올립니다. 이미지는 개발하는 맥(ARM)에서 만들어 보냅니다.

```
브라우저 ─HTTPS→ Cloudflare ─터널→ cloudflared ─┬ /api/ → backend:8080
                                               └ 나머지 → frontend:3000
```

## 지킬 것

- **서버에 설치하거나 바꾸는 것은 무엇이든 하기 전에 서버 주인에게 묻습니다.**
- 서버에는 이미 도는 다른 서비스가 있습니다. 그 서비스와 도커 설정, 방화벽, 서버 시간대를 건드리지 않습니다.
- **서버에서 `cloudflared service install`, `cloudflared service uninstall`, `systemctl`로 cloudflared를 건드리지 않습니다.** 다른 서비스가 쓰는 cloudflared가 이미 돌고 있습니다. 우리 것은 compose 안의 컨테이너로만 켭니다.
- `docker volume prune`, `docker system prune`, `docker image prune -a`를 쓰지 않습니다. 데이터나 되돌릴 이미지가 지워질 수 있습니다.
- `docker-compose.yml`에 `ports`를 적지 않습니다. 도커가 연 포트는 방화벽을 지나치고, 백엔드가 밖에 열리면 사용자 IP를 속일 수 있습니다.
- 비밀 값은 서버의 `.env`에만 적습니다. `docker compose config`, `docker inspect`, `docker ps --no-trunc`의 결과에는 비밀 값이 보이니 채팅이나 지라에 붙여 넣지 않습니다.
- 서버에 적용된 Flyway 파일(`V숫자__...sql`)은 한 글자도 고치지 않습니다. 고치면 백엔드가 켜지지 않습니다.

명령에서 `서버`는 ssh로 접속하는 서버 이름으로 바꿉니다. 괄호 `( )`로 묶인 명령은 통째로 붙여 넣습니다.

## 1. 처음 한 번 준비

### docker compose 설치 (서버, 주인 허락 뒤에만)

서버에 `docker compose`가 없습니다. 공식 플러그인 파일 하나만 넣습니다. 패키지(apt)로 설치하지 않습니다. 파일을 지우면 원래대로 돌아갑니다.

```bash
(
  set -e
  V=v5.8.1; F=docker-compose-linux-aarch64
  cd "$(mktemp -d)"
  curl -fLO "https://github.com/docker/compose/releases/download/$V/$F"
  curl -fLO "https://github.com/docker/compose/releases/download/$V/$F.sha256"
  sha256sum -c "$F.sha256"
  mkdir -p ~/.docker/cli-plugins
  install -m 755 "$F" ~/.docker/cli-plugins/docker-compose
  docker compose version
)
```

마지막 줄에 버전이 나와야 설치된 것입니다.

### 볼륨과 `.env`

서버에서

```bash
docker volume create commit4-mysql
docker volume create commit4-redis
docker volume create commit4-files
mkdir -p ~/commit4
```

맥의 저장소 맨 위에서

```bash
scp deploy/docker-compose.yml deploy/.env.example 서버:commit4/
```

다시 서버에서

```bash
cd ~/commit4
cp .env.example .env && chmod 600 .env
openssl rand -hex 24    # 비밀번호나 JWT_SECRET 하나마다 한 번씩 돌려 새 값을 씁니다
nano .env
```

소셜 로그인 칸은 첫 배포에서 비워 둡니다. `IMAGE_TAG`는 2장에서 채웁니다.

### Cloudflare (주인이 화면에서)

1. Zero Trust → Integrations → Identity providers에 One-time PIN이 있는지 보고, 없으면 더합니다. 없으면 Cloudflare 계정이 없는 팀원은 못 들어옵니다.
2. Access에 앱을 만들어 `choechoejong.tmdghks.dev`를 넣고 팀원 이메일만 허용합니다. 경로 칸은 비워 주소 전체를 막습니다. **이것을 터널보다 먼저 합니다.** 거꾸로 하면 잠깐 공개됩니다.
3. 새 터널을 만들고 토큰만 서버 `.env`의 `TUNNEL_TOKEN`에 넣습니다. 화면이 보여 주는 설치 명령은 실행하지 않습니다.
4. 새 터널에 주소 `choechoejong.tmdghks.dev`를 이 순서로 붙입니다. 원래 있던 터널과 DNS 기록은 고치지 않습니다.

| 순서 | 경로 | 보낼 곳 |
| --- | --- | --- |
| 1 | `^/api/` | `http://backend:8080` |
| 2 | (비움) | `http://frontend:3000` |

## 2. 이미지 만들어 보내기 (맥)

최신 develop을 합친 브랜치의 저장소 맨 위에서 합니다. `git status`에 커밋하지 않은 변경이 없어야 합니다.

```bash
(
  set -euo pipefail
  TAG=$(git rev-parse --short HEAD)
  docker build --platform linux/arm64 -t commit4-backend:$TAG backend
  docker build --platform linux/arm64 -t commit4-frontend:$TAG frontend
  docker save commit4-backend:$TAG commit4-frontend:$TAG | gzip | ssh 서버 'gunzip | docker load'
  echo "IMAGE_TAG=$TAG"
)
```

마지막에 나온 `IMAGE_TAG=...`를 서버의 `.env`에 적습니다. `deploy/docker-compose.yml`이 바뀌었으면 1장의 `scp`로 다시 보내고, `.env.example`에 새로 생긴 이름을 `.env`에도 더합니다.

## 3. 켜기 (서버)

**두 번째 배포부터는 먼저 백업합니다 (4장).**

```bash
cd ~/commit4
df -h /; free -h        # 디스크와 메모리를 먼저 봅니다
docker compose up -d --wait
docker compose ps
```

실패하면 `docker compose logs --tail 100 backend`를 봅니다. `failed migration`이 있으면 5장으로 갑니다.

확인할 것

1. **시크릿 창**으로 `https://choechoejong.tmdghks.dev`와 `https://choechoejong.tmdghks.dev/api/v1/health`를 엽니다. 둘 다 Access 화면이 나와야 합니다. 서비스가 바로 보이면 `docker compose stop cloudflared`로 닫고 Access를 고칩니다.
2. 개발용 토큰 API가 없는지 서버에서 봅니다. `404`가 나와야 합니다.

   ```bash
   docker compose exec -T frontend node -e "fetch('http://backend:8080/api/v1/dev/token',{method:'POST'}).then(r=>console.log(r.status))"
   ```

3. `docker compose logs backend | grep 'profile is active'`에 `"prod"`가 나오는지 봅니다.
4. Access를 통과한 뒤 `/api/v1/health`에 `"status":"UP"`이 나오는지, 가입, 로그인, 파일 올리기가 되는지 봅니다.
5. `docker ps`의 우리 컨테이너에 `0.0.0.0:`이 하나도 없는지 봅니다.
6. 이미 돌던 다른 서비스가 그대로 열리는지, `docker stats --no-stream`의 메모리가 한도보다 넉넉히 낮은지 봅니다.

끄기는 `docker compose down`입니다. 볼륨은 남습니다. `docker volume rm commit4-...`은 데이터를 지웁니다.

## 4. 백업과 되살리기 (서버)

### 백업

백엔드가 잠깐 멈춥니다. 실패해도 다시 켜집니다.

```bash
cd ~/commit4
(
  set -euo pipefail; umask 077
  D=backup-$(date +%Y%m%d-%H%M); mkdir "$D"
  trap 'docker compose start backend' EXIT
  docker compose stop backend     # DB 와 파일이 서로 맞게
  docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump -uroot --single-transaction --no-tablespaces "$MYSQL_DATABASE"' | gzip > "$D/db.sql.gz"
  docker run --rm --memory 256m -v commit4-files:/data/files:ro --entrypoint tar redis:8.4 -C /data/files -cf - . > "$D/files.tar"
  gunzip -c "$D/db.sql.gz" | tail -1 | grep 'Dump completed'
  tar -tf "$D/files.tar" > /dev/null
  (cd "$D" && sha256sum db.sql.gz files.tar > SHA256SUMS)
  echo "백업 정상: $D"
)
```

**`백업 정상`이 나와야 백업된 것입니다.** 안 나왔으면 그 폴더는 쓰지 않습니다.

맥으로도 복사합니다: `scp -r 서버:commit4/backup-날짜 .` 개인정보가 들어 있으니 저장소나 채팅에 올리지 않습니다. 맥으로 옮긴 뒤 서버에는 최근 3개만 남기고 지웁니다. 쌓이면 디스크가 차서 다른 서비스까지 멈출 수 있습니다.

### 되살리기

**지금 데이터를 지우고 백업으로 바꿉니다.** 되도록 지금 상태도 먼저 백업합니다. `.env`의 `IMAGE_TAG`가 켜려는 판의 번호인지 봅니다. 첫 줄의 폴더 이름을 바꿔 통째로 붙여 넣습니다.

```bash
cd ~/commit4; D=backup-날짜
(
  set -euo pipefail
  (cd "$D" && sha256sum -c SHA256SUMS)     # 백업이 없거나 깨졌으면 여기서 멈춥니다
  docker compose stop backend
  # 모두 로그아웃. 안 하면 옛 로그인으로 남의 계정에 들어갈 수 있습니다
  docker compose exec -T redis redis-cli FLUSHALL
  sed -i.old "s/^JWT_SECRET=.*/JWT_SECRET=$(openssl rand -hex 32)/" .env && rm .env.old
  docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -e "DROP DATABASE IF EXISTS \`$MYSQL_DATABASE\`; CREATE DATABASE \`$MYSQL_DATABASE\`"'
  gunzip -c "$D/db.sql.gz" | docker compose exec -T mysql sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot "$MYSQL_DATABASE"'
  docker run --rm -i --memory 256m -v commit4-files:/data/files --entrypoint sh redis:8.4 -c 'find /data/files -mindepth 1 -delete && tar -C /data/files -xpf -' < "$D/files.tar"
  # start 로 켜면 새 JWT_SECRET 이 안 들어갑니다. 백엔드와 프론트를 모두 .env 의 IMAGE_TAG 판으로 켭니다
  docker compose up -d --wait
  echo "되살리기 끝"
)
```

`되살리기 끝`이 나와야 끝난 것입니다. 중간에 멈추면 백엔드가 꺼진 채로 있습니다. 원인을 고치고 처음부터 다시 돌립니다. 되살린 뒤에는 모두 다시 로그인해야 합니다.

## 5. 이전 판으로 되돌리기 (서버)

1. 먼저 `docker compose logs backend | grep 'failed migration'`을 봅니다. **나오면 DB가 반만 바뀐 것입니다.** 이전 판이 켜지더라도 `IMAGE_TAG`를 이전 번호로 바꾸고 배포 전 백업으로 되살립니다.
2. 안 나오면 `.env`의 `IMAGE_TAG`를 이전 커밋 번호로 바꾸고 `docker compose up -d --wait`
3. 새 판이 DB의 칸을 지우거나, 이름을 바꾸거나, 필수 칸을 더했다면 이전 판이 켜지지 않거나 저장이 실패할 수 있습니다. 그때도 배포 전 백업으로 되살립니다.

되돌린 뒤 `docker compose ps`에서 `commit4-backend`와 `commit4-frontend`의 번호가 둘 다 이전 커밋 번호인지 봅니다. 다르면 `IMAGE_TAG`를 확인하고 `docker compose up -d --wait`를 다시 돌립니다.

백업 뒤에 쌓인 데이터는 없어집니다. 이미지는 최근 3개만 남기고 태그를 골라 지웁니다: `docker image rm commit4-backend:옛번호 commit4-frontend:옛번호`

## 6. 나중에 소셜 로그인 켜기

첫 배포에서는 뺐습니다. 버튼은 보이지만 누르면 "아직 쓸 수 없어요"라고 나옵니다.

1. 각 개발자 사이트에 돌아올 주소를 등록합니다: `https://choechoejong.tmdghks.dev/oauth/kakao`, `/oauth/naver`, `/oauth/google`
2. 서버 `.env`에 `KAKAO_CLIENT_ID`, `KAKAO_CLIENT_SECRET` 같은 값을 넣습니다.
3. 2장의 프론트 `docker build`에 `--build-arg NEXT_PUBLIC_KAKAO_CLIENT_ID=값`을 더해(네이버는 `NAVER`, 구글은 `GOOGLE`) 이미지를 다시 만들고 켭니다. Client ID는 누구나 볼 수 있는 값입니다. Secret은 여기에 넣지 않습니다.

## 알아 둘 것

- `.env`에서 DB 비밀번호만 바꾸면 접속이 안 됩니다. DB를 처음 만들 때만 적용됩니다.
- AI는 `.env`에 `GEMINI_API_KEY`(값은 저장소, 채팅, 지라에 적지 않습니다)를 넣고 `AI_REAL_POSTINGS_ENABLED=true`로 두면 공고 요건 정리만 켜집니다. 켜면 그전에 가져와 대기 중이던 공고도 AI로 갑니다. 키가 없어도 서버는 뜹니다.
- 회원 문서를 AI로 보내는 맞춤 분석과 문서 검토는 막혀 있습니다(`AI_MEMBER_DOCUMENTS_ENABLED=false`). 풀 때는 `.env`에서 `true`로 바꾸고 `docker compose up -d --wait backend`를 실행합니다. 무료 Gemini는 보낸 글을 제품 개선에 쓸 수 있으므로 무료를 쓰는 동안은 풀지 않습니다.
- 공고는 처음에 하나도 없습니다. 수집기는 모두 꺼져 있습니다 (`backend/COLLECTOR.md`). `CRAWL_CONTACT`를 비우면 새벽 4시마다 "수집하지 않음" 로그가 한 줄 남습니다. 문제가 아닙니다.
- 휴대폰 인증 문자는 아직 가지 않습니다. 문자 서비스가 정해지지 않았습니다. 그래서 인증이 필요한 커리어 정보 저장도 할 수 없습니다.
- 메모리 한도는 모두 합쳐 약 4.4GB입니다. 서버에 스왑이 없으니 한도를 지우지 않습니다.
