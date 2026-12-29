# 최최종

취업을 준비하며 지원한 공고와 서류를 함께 관리하는 서비스입니다.

> 프로그래머스 백엔드 데브코스 14기 16회차 3팀 (COMMIT4)

## 폴더

| 폴더 | 내용 |
| --- | --- |
| `backend/` | Spring Boot 서버 |
| `frontend/` | Next.js 화면 |
| `.github/` | PR 템플릿, GitHub Actions |
| `docker-compose.yml` | 개발용 MySQL, Redis |

## 실행 방법

### 준비물

| 도구 | 버전 | 확인 |
| --- | --- | --- |
| Docker Desktop | 최신 | `docker --version` |
| Java | 25 | `java -version` |
| Node | 26 (`frontend/.nvmrc`) | `node -v` |
| pnpm | 12 이상 | `pnpm -v` |

### 0. 깃 훅 설치 (처음 한 번)

```bash
pnpm install              # 저장소 루트에서. 커밋할 때 규칙 검사가 켜집니다
```

### 1. 환경변수 파일 만들기 (처음 한 번)

```bash
cp .env.example .env
```

`.env`를 열어 `MYSQL_` 값 네 개를 채웁니다. 내 컴퓨터에서만 쓰는 값이고 `.env`는 깃에 올라가지 않습니다. 채울 때 지킬 것:

- `MYSQL_USER`에는 `root`가 아닌 이름을 씁니다. 예: `commit4`
- 비밀번호는 **따옴표와 공백 없이 영어와 숫자로만** 씁니다. 도커와 스프링이 따옴표를 다르게 읽어서 접속이 안 될 수 있습니다
- 값은 DB를 **처음 켤 때만** 적용됩니다. 나중에 바꾸려면 `docker compose down -v`로 데이터를 지우고 다시 켭니다

### 2. DB 켜기

```bash
docker compose up -d      # MySQL 8.4, Redis 8.4
docker compose ps         # 둘 다 healthy 인지 확인
```

끌 때는 `docker compose down`, 데이터까지 지울 때는 `docker compose down -v`입니다.

### 3. 백엔드 켜기

백엔드와 프론트는 계속 켜 두는 명령이라 **각각 새 터미널을 열고 저장소 루트에서 시작**합니다.

```bash
cd backend
./gradlew bootRun         # http://localhost:8080
```

`local` 프로필이 루트의 `.env`를 읽어 DB에 붙습니다. `curl localhost:8080/api/v1/health`가 `"status":"UP"`이면 성공입니다. API 문서는 `http://localhost:8080/swagger-ui.html`입니다.

IntelliJ에서 실행할 때도 작업 폴더가 `backend/`나 루트이면 `.env`를 읽습니다.

`local`로 켜면 지어낸 시험용 공고 26개가 들어갑니다(`backend/src/main/resources/db/seed/postings.sql`). 켤 때마다 마감일이 오늘 기준으로 새로 맞춰지고 중복은 생기지 않습니다. 넣지 않으려면 `SEED_ENABLED=false ./gradlew bootRun`으로 켭니다.

### 4. 프론트 켜기

```bash
cd frontend
pnpm install
cp .env.example .env.local   # 처음 한 번
pnpm dev                     # http://localhost:3000
```

공고 메뉴(`http://localhost:3000/jobs`)에 공고 목록이 보이면 끝입니다.

### 5. 상황판 켜기 (필요할 때만)

서버 상태를 그라파나로 봅니다. 백엔드를 켠 상태에서 루트의 `.env`에 `GRAFANA_ADMIN_PASSWORD`를 넣고 실행합니다.

```bash
docker compose --profile monitoring up -d
```

`http://localhost:3001`에 `admin`과 넣은 비밀번호로 들어가면 "최최종" 폴더에 "서버 상태"와 "AI 호출" 상황판이 있습니다. AI 호출 상황판의 모델 이름은 설정한 모델, other, none 셋으로만 나뉩니다. 상황판만 끌 때는 `docker compose --profile monitoring stop grafana prometheus`입니다(`down`은 MySQL과 Redis까지 끕니다).

- 흐름: 백엔드가 관리용 포트 9091(`/actuator/prometheus`)에 숫자를 내놓음 → Prometheus(`http://localhost:9090`)가 15초마다 읽음 → Grafana가 그림
- 9091은 내 컴퓨터 안에서만 열립니다. 서비스 포트 8080에서는 Actuator 주소가 열리지 않습니다
- 상황판은 `monitoring/grafana/dashboards/`의 파일입니다. 화면에서 고친 것은 저장되지 않으니, 화면에서 JSON을 복사해 파일에 붙여 넣습니다
- 맥과 윈도우의 Docker Desktop 기준입니다. 리눅스에서는 Prometheus가 내 컴퓨터의 9091에 닿지 않습니다

#### 숫자 남기는 법

- 스프링의 `MeterRegistry`를 받아 `Counter`(횟수), `Timer`(걸린 시간), `Gauge`(지금 값)를 씁니다
- 이름은 `도메인.무엇` 모양의 영어 소문자와 점으로 짓습니다. 예: `crawl.postings.saved`, `ai.call.duration`
- 이름표(tag)에는 가짓수가 적고 정해진 값만 씁니다. 예: `source`, `result`
- **이름, 이메일, 문서 내용, 회원 번호, 공고 번호, 공고 주소, 사용자 데이터에서 온 회사 이름은 숫자와 이름표에 넣지 않습니다.** 설정에 적어 둔 수집기 이름은 넣어도 됩니다

### 테스트

저장소 루트에서 실행합니다.

```bash
(cd backend && ./gradlew build)    # 포맷 검사 + 테스트. Docker가 켜져 있어야 합니다
(cd frontend && pnpm test)         # 단위 테스트
```

백엔드 테스트는 H2 대신 Testcontainers로 MySQL과 Redis 컨테이너를 띄워서 돕니다. `docker compose`를 켜 두지 않아도 됩니다.

### 자주 막히는 곳

- 포트가 이미 쓰이고 있음: `.env`의 `DB_PORT`, `REDIS_PORT`를 바꿉니다
- 백엔드 8080이 겹침: `SERVER_PORT=8081 ./gradlew bootRun`으로 켜고, `frontend/.env.local`의 `NEXT_PUBLIC_API_BASE_URL`을 `http://localhost:8081`로 바꾼 뒤 프론트를 다시 켭니다
- `docker compose up`이 "MYSQL_DATABASE 를 넣어 주세요"로 멈춤: `.env`를 만들지 않았거나 값이 비어 있습니다
- 백엔드 테스트가 Docker 오류로 실패: Docker Desktop을 켭니다

## 규칙 검사

규칙은 노션 「깃 컨벤션」과 같고, 내 컴퓨터와 깃헙에서 두 번 검사합니다.

| 언제 | 무엇을 | 어디서 |
| --- | --- | --- |
| 커밋할 때 | 스테이징한 파일 포맷 맞추기 (백엔드 Spotless, 프론트 ESLint·Prettier) | `.husky/pre-commit`, `lint-staged.config.mjs` |
| 커밋할 때 | 커밋 메시지 `type: 요약 (CM4-번호)` | `.husky/commit-msg`, `commitlint.config.mjs` |
| push 할 때 | 브랜치 이름 `feat/CM4-번호-be-기능` | `.husky/pre-push` |
| PR 을 열 때 | 브랜치 이름, PR 제목, PR 안의 커밋 메시지 | `.github/workflows/pr-rules.yml` |
| PR 을 열 때, develop·main 에 병합될 때 | 바뀐 폴더만 빌드·테스트·포맷 검사 | `.github/workflows/ci.yml` |
| 백엔드를 컴파일할 때 (`./gradlew build`, CI) | Error Prone 정적 검사: 흔한 버그 패턴 | `backend/build.gradle.kts` |

- 커밋 종류: `feat`, `fix`, `refactor`, `style`, `docs`, `test`, `chore`, `build`
- 커밋 예: `feat: 로그인 토큰 발급 (CM4-14)`
- 커밋이 막히면 터미널에 이유가 나옵니다. 메시지를 고쳐 다시 커밋하면 됩니다
- 코드 검사 도구
  - 백엔드: Spotless(모양), Error Prone(버그 패턴). Error Prone 은 기본 규칙만 켜 두었습니다. ERROR 는 빌드를 막고 WARNING 은 경고만 남깁니다. 컴파일이 필요해 커밋 때는 돌지 않고, `./gradlew build` 와 CI 에서 돕니다
  - 프론트: Prettier(모양), ESLint(next, TypeScript, React Hooks, 접근성, TanStack Query 추천 규칙 + import 정렬, 중복 import 금지, `import type`). 팀이 더한 규칙은 모두 `eslint --fix` 로 자동으로 고쳐집니다
- VS Code 를 쓰면 `.vscode/settings.json` 덕분에 저장할 때 Prettier 가 돕니다. IntelliJ 는 설정에서 Prettier 를 따로 켜 주세요

## 연동 (Jira, 슬랙, 리뷰어)

| 하는 일 | 어떻게 | 파일 |
| --- | --- | --- |
| 브랜치를 처음 push 하면 Jira 이슈를 '진행 중'으로 ('할 일'일 때만) | GitHub Actions + Jira API | `.github/workflows/jira-sync.yml` |
| PR 을 열거나 고치면 Jira 에 PR 링크 댓글 (한 번만) | 위와 같음 | 위와 같음 |
| develop 에 병합되면(hotfix 는 main) Jira 이슈를 '완료'로 | 위와 같음 | 위와 같음 |
| PR 을 열면 리뷰어 한 명을 돌아가며 지정 | GitHub Actions | `.github/workflows/reviewer-rotation.yml` |
| 리뷰어로 지정되면 슬랙 DM 으로 알림 | 슬랙의 GitHub 앱 | 팀원마다 `/github signin` |
| 리뷰, 댓글 알림을 슬랙 채널로 | 슬랙의 GitHub 앱 | 채널에서 `/github subscribe` (해 둠) |
| (선택) 리뷰 요청을 웹훅으로 채널에 멘션 | GitHub Actions + 슬랙 웹훅 | `.github/workflows/slack-review.yml` |

PR 을 열 때는 Jira 상태를 바꾸지 않습니다. 상태는 할 일 → 진행 중 → 완료 세 가지만 씁니다.
PR 에서는 브랜치 이름의 이슈 키와 PR 제목의 이슈 키가 같아야 Jira 가 움직입니다 (`pr-rules.yml` 도 이것을 검사합니다).
저장소가 공개라서 PR 에는 Jira 주소, 이슈 제목, 담당자를 올리지 않습니다.

### 리뷰어 돌아가며 지정

노션 협업 규칙 「리뷰어는 돌아가면서 맡기」를 따릅니다.

- PR 을 열면 네 명(`Minse5k`, `qswd0821`, `tmdghks-dev`, `Newtypeman-1`) 중 작성자를 뺀 사람에게서 한 명을 고릅니다
- 리뷰 요청을 가장 오래전에 받은 사람이 뽑힙니다. 한 번도 안 받은 사람이 먼저이고, 같으면 위 순서대로입니다
- 따로 기록을 저장하지 않고 깃헙의 '리뷰 요청' 기록을 읽습니다. 손으로 지정한 리뷰어도 함께 셉니다
- 이미 리뷰어가 있거나 draft 인 PR 은 건드리지 않습니다. 사람을 바꾸려면 워크플로의 `REVIEWERS` 를 고칩니다

### 처음 한 번 해 둘 설정 (저장소 관리자)

깃헙 저장소 → Settings → Secrets and variables → Actions 에 넣습니다. 값이 없으면 해당 단계는 경고만 남기고 건너뜁니다. Jira 는 시크릿 세 개가 모두 있어야 돕니다.

| 종류 | 이름 | 값 |
| --- | --- | --- |
| Secret | `JIRA_BASE_URL` | `https://<사이트>.atlassian.net` |
| Secret | `JIRA_USER_EMAIL` | Jira 계정 이메일 |
| Secret | `JIRA_API_TOKEN` | Jira API 토큰 (Atlassian 계정 설정 → 보안 → API 토큰) |
| Variable (선택) | `JIRA_TODO_STATUS`, `JIRA_IN_PROGRESS_STATUS`, `JIRA_DONE_STATUS` | 상태 이름이 '할 일', '진행 중', '완료'와 다를 때만 |
| Variable (선택) | `JIRA_PR_CARD` | `true` 면 PR 에 Jira 이슈 카드 댓글(이슈 키, 유형, 상태만). 기본은 끔 |
| Secret (선택) | `SLACK_WEBHOOK_URL` | 웹훅 알림을 쓸 때만. 슬랙 Incoming Webhook 주소 |
| Variable (선택) | `SLACK_USER_MAP` | 웹훅 알림을 쓸 때만. 깃헙 아이디 → 슬랙 멤버 ID. 예: `{"Minse5k":"U01AAAA"}` |

### 슬랙 알림 (GitHub 슬랙 앱)

슬랙 관리자 승인이 필요 없는 GitHub 슬랙 앱으로 알림을 받습니다.

- **팀원마다 한 번**: 슬랙에서 `/github signin` 을 입력해 깃헙 계정을 연결합니다. 연결해야 리뷰어로 지정될 때 DM 을 받습니다
- **채널 구독은 이미 해 두었습니다.** 알림 채널에서 아래 명령을 실행해 리뷰와 댓글 알림이 채널로 옵니다

```text
/github subscribe prgrms-be-devcourse/NBE14-16-2-TEAM3-COMMIT4 reviews comments
```

`slack-review.yml`(웹훅으로 채널에서 리뷰어를 멘션)은 선택 사항입니다. `SLACK_WEBHOOK_URL` 이 없으면 경고만 남기고 건너뛰며, 지금은 쓰지 않습니다.

## 브랜치

| 브랜치 | 용도 |
| --- | --- |
| `main` | 배포 브랜치 (직접 push 금지) |
| `develop` | 개발 통합 브랜치 (직접 push 금지) |
| `feat/CM4-{번호}-{파트}-{기능}` | 기능 구현 |
| `fix/CM4-{번호}-{파트}-{기능}` | 개발 중 발견한 버그 수정 |
| `hotfix/CM4-{번호}-{파트}-{기능}` | 배포된 main의 급한 버그 수정 |

파트는 `be` 또는 `fe`로 씁니다. 예: `feat/CM4-14-be-login-token`

커밋 메시지, PR, 코드 리뷰 규칙은 노션의 「깃 컨벤션」을 따릅니다.
