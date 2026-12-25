import { defineConfig } from "vitest/config";

export default defineConfig({
  // tsconfig의 `@/` 경로를 테스트에서도 알아듣게 한다.
  resolve: { tsconfigPaths: true },
});
