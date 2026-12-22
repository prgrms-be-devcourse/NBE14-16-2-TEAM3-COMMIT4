// 커밋할 때 스테이징된 파일에만 포맷터와 린터를 돌린다.
// lint-staged 는 저장소 루트에서 명령을 실행하므로 각 파트의 도구는 그 폴더에서 실행한다.
// 스테이징하지 않은 변경은 .husky/pre-commit 의 --hide-unstaged 가 잠시 숨겨 커밋에 섞이지 않게 한다.

// Windows 에서는 gradlew(셸 스크립트)가 역슬래시 경로로 실행돼 자기 폴더를 찾지 못하므로 gradlew.bat 을 쓴다.
const gradlew = process.platform === "win32" ? "./backend/gradlew.bat" : "./backend/gradlew";

const lintStagedConfig = {
  // 프론트: ESLint 로 고칠 수 있는 것은 고치고, Prettier 로 모양을 맞춘다
  "frontend/**/*.{js,jsx,mjs,cjs,ts,tsx}": [
    "pnpm --dir frontend exec eslint --fix --max-warnings 0",
    "pnpm --dir frontend exec prettier --write",
  ],
  "frontend/**/*.{json,css,md,yml,yaml}": "pnpm --dir frontend exec prettier --write",

  // 백엔드: Spotless 를 스테이징한 파일 하나씩에만 돌린다 (spotlessIdeHook = 파일 하나만 고치기)
  "backend/**/*.{java,kts}": (files) =>
    files.map((file) => `${gradlew} -p backend spotlessApply --quiet "-PspotlessIdeHook=${file}"`),
};

export default lintStagedConfig;
