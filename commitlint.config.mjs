// 커밋 메시지 규칙 (노션 「깃 컨벤션」)
//   type: 요약 (CM4-번호)
//   예) feat: 로그인 토큰 발급 (CM4-14)
// hotfix 브랜치에서는 type 으로 fix 만 쓴다.
// 예외는 git 이 만드는 Merge 메시지뿐이다 (commitlint 기본 예외 목록은 끈다).
import { execSync } from "node:child_process";

const TYPES = ["feat", "fix", "refactor", "style", "docs", "test", "chore", "build"];

// 지금 브랜치. 깃헙 Actions 의 PR 검사에서는 GITHUB_HEAD_REF 에 PR 브랜치가 들어 있다.
function currentBranch() {
  if (process.env.GITHUB_HEAD_REF) {
    return process.env.GITHUB_HEAD_REF;
  }
  try {
    return execSync("git rev-parse --abbrev-ref HEAD", { stdio: ["ignore", "pipe", "ignore"] })
      .toString()
      .trim();
  } catch {
    return "";
  }
}

const isHotfix = currentBranch().startsWith("hotfix/");

const commitlintConfig = {
  extends: ["@commitlint/config-conventional"],
  defaultIgnores: false,
  ignores: [(message) => /^Merge (branch|pull request|remote-tracking branch) /.test(message)],
  parserPreset: {
    parserOpts: {
      // 요약은 공백이 아닌 글자로 시작해야 한다
      headerPattern: /^(\w+): (\S.*?)(?: \((CM4-\d+)\))?$/,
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
    "type-empty": [2, "never"],
    "type-enum": [2, "always", isHotfix ? ["fix"] : TYPES],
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
