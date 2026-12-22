// 커밋할 때 스테이징된 파일에만 포맷터와 린터를 돌린다.
// lint-staged 는 저장소 루트에서 명령을 실행하므로 각 파트의 도구는 그 폴더에서 실행한다.
const lintStagedConfig = {
  // 프론트: ESLint 로 고칠 수 있는 것은 고치고, Prettier 로 모양을 맞춘다
  "frontend/**/*.{js,jsx,mjs,cjs,ts,tsx}": [
    "pnpm --dir frontend exec eslint --fix --max-warnings 0",
    "pnpm --dir frontend exec prettier --write",
  ],
  "frontend/**/*.{json,css,md,yml,yaml}": "pnpm --dir frontend exec prettier --write",

  // 백엔드: Spotless 는 파일 목록을 받지 않으므로 바뀐 파일이 있으면 한 번만 돌린다
  "backend/**/*.{java,kts}": () => "./backend/gradlew -p backend spotlessApply --quiet",
};

export default lintStagedConfig;
