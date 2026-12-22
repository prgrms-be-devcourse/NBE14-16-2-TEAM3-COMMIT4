// 커밋 메시지 규칙 (노션 「깃 컨벤션」)
//   type: 요약 (CM4-번호)
//   예) feat: 로그인 토큰 발급 (CM4-14)
// hotfix 브랜치에서도 type 은 fix 를 쓴다.
// Merge, Revert 처럼 git 이 만드는 메시지는 commitlint 가 알아서 건너뛴다.
const TYPES = ["feat", "fix", "refactor", "style", "docs", "test", "chore", "build"];

const commitlintConfig = {
  extends: ["@commitlint/config-conventional"],
  parserPreset: {
    parserOpts: {
      headerPattern: /^(\w+): (.+?)(?: \((CM4-\d+)\))?$/,
      headerCorrespondence: ["type", "subject", "ticket"],
    },
  },
  plugins: [
    {
      rules: {
        "ticket-empty": ({ ticket }) => [
          Boolean(ticket),
          "제목 끝에 Jira 티켓 번호를 붙여 주세요. 예) feat: 로그인 토큰 발급 (CM4-14)",
        ],
      },
    },
  ],
  rules: {
    "ticket-empty": [2, "always"],
    "type-enum": [2, "always", TYPES],
    "scope-empty": [2, "always"],
    "subject-empty": [2, "never"],
    "subject-case": [0],
    "subject-full-stop": [0],
    "header-max-length": [2, "always", 100],
    "body-max-line-length": [0],
    "footer-max-line-length": [0],
  },
};

export default commitlintConfig;
