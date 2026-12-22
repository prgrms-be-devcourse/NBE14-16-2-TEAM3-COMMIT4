import pluginQuery from "@tanstack/eslint-plugin-query";
import { defineConfig, globalIgnores } from "eslint/config";
import nextVitals from "eslint-config-next/core-web-vitals";
import nextTs from "eslint-config-next/typescript";
import prettier from "eslint-config-prettier/flat";
import simpleImportSort from "eslint-plugin-simple-import-sort";

const eslintConfig = defineConfig([
  ...nextVitals,
  ...nextTs,
  ...pluginQuery.configs["flat/recommended"],
  // 팀 규칙: 자동으로 고칠 수 있는 정리 규칙만 켠다 (커밋할 때 eslint --fix 가 고쳐 준다)
  {
    plugins: { "simple-import-sort": simpleImportSort },
    rules: {
      // import 순서: 패키지 → @/ 내부 경로 → 상대 경로 순으로 묶고 묶음 안은 알파벳 순
      // (next 에 들어 있는 eslint-plugin-import 의 import/order 는 ESLint 10 에서 고칠 때 오류가 나서 이 플러그인을 쓴다)
      "simple-import-sort/imports": "error",
      "simple-import-sort/exports": "error",
      // 같은 파일을 두 번 import 하지 않기 (타입 import 도 값 import 와 한 줄로 합친다)
      "import/no-duplicates": ["error", { "prefer-inline": true }],
      // 타입만 쓰는 import 는 import type 으로 (빌드 결과에서 빠지게)
      "@typescript-eslint/consistent-type-imports": ["error", { fixStyle: "inline-type-imports" }],
    },
  },
  // 포맷은 Prettier 가 맡으므로 겹치는 ESLint 규칙을 끈다. 항상 마지막에 둔다.
  prettier,
  globalIgnores([".next/**", "out/**", "build/**", "next-env.d.ts"]),
]);

export default eslintConfig;
