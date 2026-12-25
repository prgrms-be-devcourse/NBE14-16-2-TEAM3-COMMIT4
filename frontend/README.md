# frontend

최최종 화면 (Next.js App Router, TypeScript, 공용 CSS + CSS Module, TanStack Query)

## 준비

- Node 26 (`.nvmrc`). nvm을 쓰면 `nvm use`
- pnpm 12 이상

## 실행

```bash
pnpm install
cp .env.example .env.local   # 백엔드 주소가 다르면 고친다
pnpm dev                     # http://localhost:3000
```

백엔드가 켜져 있으면 공고 메뉴(`/jobs`)에 공고 목록이 보입니다.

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

| 폴더                | 내용                                                  |
| ------------------- | ----------------------------------------------------- |
| `src/app/`          | 화면(라우트)과 공통 레이아웃                          |
| `src/components/`   | 여러 화면에서 쓰는 컴포넌트                           |
| `src/lib/api/`      | 서버를 부르는 공통 함수(`apiFetch`)와 응답 타입       |
| `src/styles/`       | 디자인 값(`tokens.css`)과 공용 부품(`components.css`) |
| `src/assets/icons/` | 아이콘 SVG                                            |

## 화면 꾸미기

- 색, 글꼴, 간격은 `src/styles/tokens.css`의 변수로만 씁니다: `var(--color-text)`, `var(--space-3)`
- 버튼, 카드 같은 부품은 `src/styles/components.css`의 클래스 이름을 그대로 적습니다: `className="btn primary"`
- 그 화면에만 있는 배치(간격, 칸 나누기, 너비)는 화면 옆에 `화면이름.module.css`를 만들어 적습니다
- 두 공용 파일과 아이콘은 디자인 자료에서 받은 그대로 둡니다. 직접 고치지 않고, 바꿀 것이 있으면 팀에 먼저 알립니다

## 공용 틀에 화면 넣기

메뉴와 본문 틀은 `layout.tsx`에 있으므로 화면은 `page.tsx`의 내용만 만듭니다. 화면마다 자리만 잡아 둔 `page.tsx`가 있으니 `LoginGate` 안쪽을 채웁니다.

```tsx
<LoginGate title="내 문서" description="…" ability="…" sections={["이력서"]} action="문서 추가">
  <DocumentList /> {/* "use client". 로그인한 뒤에만 그려집니다 */}
</LoginGate>
```

`LoginGate` 안쪽은 클라이언트 컴포넌트로 만들고, 내 데이터는 거기서 부릅니다. 서버 컴포넌트를 넣으면 로그인 전에도 실행되고 내용이 브라우저로 전송됩니다.

| 필요한 것              | 쓰는 법                                                                                                                                                  |
| ---------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- |
| 화면 머리              | `<PageHead title="공고" description="…">오른쪽 버튼</PageHead>`                                                                                          |
| 로그인해야 보는 화면   | `<LoginGate …>`. 로그인 전에는 화면의 틀과 로그인 안내를 보여 줍니다                                                                                     |
| 로그인해야 누르는 버튼 | `const requireLogin = useRequireLogin()` → `requireLogin(() => save(id))`                                                                                |
| 그 버튼의 자물쇠       | 버튼 글 뒤에 `<LoginLock />`. 로그인하면 사라집니다                                                                                                      |
| 로그인한 회원          | `const { status, user } = useSession()`. `status`는 `loading`(아직 모름), `guest`, `user`. 로그인 전인지는 `user`가 아니라 `status === "guest"`로 봅니다 |
| 가운데 창              | `<Dialog open={open} onClose={close} title="일정 추가">`. 넓은 창은 `wide`, 기다리는 동안 닫히지 않게 하려면 `dismissible={false}`                       |
| 삭제 전 확인           | `<ConfirmDialog … confirmLabel="삭제" onConfirm={remove} pending={isPending}>`. `pending` 동안에는 닫히지 않습니다                                       |
| 짧은 알림 글           | `const toast = useToast()` → `toast("저장했어요")`                                                                                                       |
| 빈 화면 안내           | `<EmptyState title="…" description="…">바로 가는 버튼</EmptyState>`                                                                                      |
