#!/usr/bin/env bash
# Jira REST API(v3) 호출 헬퍼
# 사용법:
#   jira.sh transition <이슈 키> <상태 이름> [허용할 현재 상태]
#     예) jira.sh transition CM4-12 "진행 중" "할 일"   (지금 '할 일'일 때만 옮긴다)
#   jira.sh comment <이슈 키> <문구> <링크>
#     같은 문구와 링크의 댓글이 이미 있으면 다시 달지 않는다 (재실행, 다시 열기 대비)
#   jira.sh issue-card <이슈 키>
#     PR 댓글용 마크다운. 공개 저장소라 이슈 키, 유형, 상태만 넣는다 (Jira 주소, 제목, 담당자는 넣지 않음)
# 필요한 환경변수: JIRA_BASE_URL, JIRA_USER_EMAIL, JIRA_API_TOKEN
set -euo pipefail

: "${JIRA_BASE_URL:?JIRA_BASE_URL 시크릿이 필요합니다}"
: "${JIRA_USER_EMAIL:?JIRA_USER_EMAIL 시크릿이 필요합니다}"
: "${JIRA_API_TOKEN:?JIRA_API_TOKEN 시크릿이 필요합니다}"

BASE_URL="${JIRA_BASE_URL%/}"

# Jira API를 호출하고 응답 본문을 출력한다. 2xx가 아니면 실패한다.
# Actions 로그가 공개라서 실패해도 응답 본문은 찍지 않는다.
jira_api() {
	local method="$1" path="$2" data="${3:-}"
	local response status body

	response=$(curl --silent --show-error --max-time 30 \
		--user "${JIRA_USER_EMAIL}:${JIRA_API_TOKEN}" \
		--header 'Accept: application/json' \
		--header 'Content-Type: application/json' \
		--request "$method" \
		${data:+--data "$data"} \
		--write-out '\n%{http_code}' \
		"${BASE_URL}/rest/api/3${path}" 2>/dev/null) || {
		echo "::error::Jira API ${method} ${path%%\?*} 호출 실패 (통신 오류)" >&2
		return 1
	}

	status="${response##*$'\n'}"
	body="${response%$'\n'*}"

	if [[ "$status" != 2* ]]; then
		echo "::error::Jira API ${method} ${path%%\?*} 실패 (HTTP ${status})" >&2
		return 1
	fi
	printf '%s' "$body"
}

# 이슈를 지정한 상태로 옮긴다. 이미 그 상태면 아무것도 하지 않는다.
# 허용할 현재 상태를 주면, 지금 상태가 그것과 다를 때 옮기지 않는다.
transition() {
	local key="$1" target="$2" allowed_from="${3:-}"
	local current transitions transition_id

	current=$(jira_api GET "/issue/${key}?fields=status" | jq -r '.fields.status.name')
	if [[ "$current" == "$target" ]]; then
		echo "${key}: 이미 '${target}' 상태입니다."
		return 0
	fi
	if [[ -n "$allowed_from" && "$current" != "$allowed_from" ]]; then
		echo "::notice::${key}: 지금 '${current}' 상태라 '${target}'(으)로 옮기지 않습니다. ('${allowed_from}'일 때만 옮김)"
		return 0
	fi

	transitions=$(jira_api GET "/issue/${key}/transitions")
	transition_id=$(jq -r --arg target "$target" \
		'[.transitions[] | select(.to.name == $target or .name == $target)][0].id // empty' \
		<<<"$transitions")

	if [[ -z "$transition_id" ]]; then
		local available
		available=$(jq -r '[.transitions[].to.name] | join(", ")' <<<"$transitions")
		echo "::error::${key}: '${current}' → '${target}' 전환을 찾을 수 없습니다. 가능한 상태: ${available}" >&2
		return 1
	fi

	jira_api POST "/issue/${key}/transitions" \
		"$(jq -n --arg id "$transition_id" '{transition: {id: $id}}')" >/dev/null
	echo "${key}: '${current}' → '${target}'"
}

# 이슈에 이미 같은 문구와 링크의 댓글이 있는지 본다 (댓글을 끝까지 조회)
# 반환값: 0 있음, 1 없음, 2 조회나 해석 실패
has_comment() {
	local key="$1" text="$2" url="$3"
	local start=0 page result found count total

	while :; do
		page=$(jira_api GET "/issue/${key}/comment?startAt=${start}&maxResults=100") || return 2
		# 한 번에 해석해서 "찾은 수 받은 수 전체 수"를 얻는다. 형식이 틀리면 jq 가 실패한다
		result=$(jq -er --arg text "$text" --arg url "$url" '
			(.total // 0) as $total
			| (.comments | if type == "array" then . else error("comments 없음") end) as $cs
			| [$cs[]
				| [.body | .. | objects | select(.type? == "text") | .text] | join("")
				| select(contains($text) and contains($url))]
			| "\(length) \($cs | length) \($total)"' <<<"$page" 2>/dev/null) || {
			echo "::error::${key}: Jira 댓글 목록을 해석하지 못했습니다." >&2
			return 2
		}
		read -r found count total <<<"$result"
		if ((found > 0)); then
			return 0
		fi
		# Jira 가 요청보다 적게 줄 수 있어 받은 개수만큼 넘긴다
		start=$((start + count))
		if ((count == 0 || start >= total)); then
			return 1
		fi
	done
}

# 이슈에 댓글을 남긴다. 문구 뒤에 링크를 붙인다. 같은 댓글이 이미 있으면 달지 않는다.
comment() {
	local key="$1" text="$2" url="$3"
	local payload status=0

	has_comment "$key" "$text" "$url" || status=$?
	case "$status" in
		0)
			echo "${key}: 같은 댓글이 이미 있어 건너뜁니다."
			return 0
			;;
		1) ;;
		*)
			echo "::error::${key}: 기존 댓글을 확인하지 못해 댓글을 달지 않습니다." >&2
			return 1
			;;
	esac

	payload=$(jq -n --arg text "$text" --arg url "$url" '{
		body: {
			type: "doc",
			version: 1,
			content: [{
				type: "paragraph",
				content: [
					{type: "text", text: $text},
					{type: "text", text: " "},
					{type: "text", text: $url, marks: [{type: "link", attrs: {href: $url}}]}
				]
			}]
		}
	}')

	jira_api POST "/issue/${key}/comment" "$payload" >/dev/null
	echo "${key}: 댓글 작성 완료"
}

# PR 댓글에 붙일 이슈 카드(마크다운)를 출력한다
issue_card() {
	local key="$1"

	jira_api GET "/issue/${key}?fields=status,issuetype" | jq -r --arg key "$key" '
		def cell: tostring | gsub("\\|"; "\\|") | gsub("\n"; " ");
		.fields as $f
		| [
			"<!-- jira-issue-card -->",
			"### 🎫 Jira \($key)",
			"",
			"| 항목 | 내용 |",
			"| --- | --- |",
			"| 유형 | \($f.issuetype.name // "-" | cell) |",
			"| 상태 | \($f.status.name // "-" | cell) |",
			"",
			"<sub>PR 생성·수정 시점의 Jira 정보입니다. 자세한 내용은 팀 Jira에서 확인하세요.</sub>"
		]
		| join("\n")'
}

command="${1:-}"
shift || true
case "$command" in
	transition) transition "$@" ;;
	comment) comment "$@" ;;
	issue-card) issue_card "$@" ;;
	*)
		echo "사용법: $0 {transition|comment|issue-card} ..." >&2
		exit 2
		;;
esac
