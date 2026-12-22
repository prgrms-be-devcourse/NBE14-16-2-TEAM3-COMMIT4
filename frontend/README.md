# frontend

서류핏 화면 (Next.js App Router, TypeScript, Tailwind CSS, TanStack Query)

## 준비

- Node 26 (`.nvmrc`). nvm을 쓰면 `nvm use`
- pnpm 12 이상

## 실행

```bash
pnpm install
cp .env.example .env.local   # 백엔드 주소가 다르면 고친다
pnpm dev                     # http://localhost:3000
```

백엔드가 켜져 있으면 첫 화면에 "서버 연결됨"이 보입니다.

## 명령

| 명령                | 하는 일             |
| ------------------- | ------------------- |
| `pnpm dev`          | 개발 서버           |
| `pnpm build`        | 배포용 빌드         |
| `pnpm lint`         | ESLint 검사         |
| `pnpm typecheck`    | 타입 검사           |
| `pnpm test`         | 단위 테스트(Vitest) |
| `pnpm format`       | Prettier로 고치기   |
| `pnpm format:check` | Prettier 검사만     |

## 폴더

| 폴더              | 내용                                            |
| ----------------- | ----------------------------------------------- |
| `src/app/`        | 화면(라우트)과 공통 레이아웃                    |
| `src/components/` | 여러 화면에서 쓰는 컴포넌트                     |
| `src/lib/api/`    | 서버를 부르는 공통 함수(`apiFetch`)와 응답 타입 |
