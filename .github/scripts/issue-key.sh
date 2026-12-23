#!/usr/bin/env bash
# 브랜치 이름과 PR 제목에서 Jira 이슈 키를 꺼낸다.
# 사용법:
#   issue-key.sh branch   HEAD(브랜치 이름)에서 키를 꺼낸다
#   issue-key.sh pr       HEAD 와 PR_TITLE 의 키가 같을 때만 키를 꺼낸다
# Jira 시크릿 세 개가 모두 있을 때만 GITHUB_OUTPUT 에 key 를 쓴다.
set -euo pipefail

mode="${1:-}"
branch_pattern='^(feat|fix|hotfix)/(CM4-[0-9]+)-'
title_pattern='\((CM4-[0-9]+)\)$'

branch_key=""
if [[ "${HEAD:-}" =~ $branch_pattern ]]; then
	branch_key="${BASH_REMATCH[2]}"
fi

title_key=""
if [[ "${PR_TITLE:-}" =~ $title_pattern ]]; then
	title_key="${BASH_REMATCH[1]}"
fi

case "$mode" in
	branch)
		if [[ -z "$branch_key" ]]; then
			echo "::notice::브랜치 '${HEAD:-}'에 Jira 이슈 키가 없어 건너뜁니다. 예) feat/CM4-12-be-login-token"
			exit 0
		fi
		key="$branch_key"
		;;
	pr)
		if [[ -z "$branch_key" || -z "$title_key" ]]; then
			echo "::notice::브랜치나 PR 제목에 Jira 이슈 키가 없어 건너뜁니다. (브랜치: ${branch_key:-없음}, 제목: ${title_key:-없음})"
			exit 0
		fi
		if [[ "$branch_key" != "$title_key" ]]; then
			echo "::warning::브랜치의 이슈 키(${branch_key})와 PR 제목의 이슈 키(${title_key})가 달라 건너뜁니다."
			exit 0
		fi
		key="$branch_key"
		;;
	*)
		echo "사용법: $0 {branch|pr}" >&2
		exit 2
		;;
esac

echo "이슈 키: ${key}"
if [[ -z "${JIRA_BASE_URL:-}" || -z "${JIRA_USER_EMAIL:-}" || -z "${JIRA_API_TOKEN:-}" ]]; then
	echo "::warning::Jira 시크릿(JIRA_BASE_URL, JIRA_USER_EMAIL, JIRA_API_TOKEN)이 모두 있지 않아 건너뜁니다."
	exit 0
fi
echo "key=${key}" >> "$GITHUB_OUTPUT"
