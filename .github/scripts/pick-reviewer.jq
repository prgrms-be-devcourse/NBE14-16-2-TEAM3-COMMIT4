# 리뷰어를 돌아가며 한 명 고른다.
# 입력: 저장소의 이슈 이벤트 배열 (최신순, gh api repos/{저장소}/issues/events 결과를 이어 붙인 것)
# 인자: $order  리뷰어 순서 (공백으로 구분)  예) "Minse5k qswd0821 tmdghks-dev Newtypeman-1"
#       $author PR 작성자 (후보에서 뺀다)
#       $pr     지금 PR 번호 (이 PR 의 이벤트는 셈에 넣지 않는다)
# 규칙: 후보 중 리뷰 요청을 가장 오래전에 받은 사람. 한 번도 안 받은 사람이 먼저이고,
#       같으면 $order 순서. 사람이 손으로 지정한 요청도 함께 센다.
# 출력: 고른 사람의 깃헙 아이디 (후보가 없으면 빈 문자열)

($order | split(" ") | map(select(. != "" and . != $author))) as $candidates
| [ .[]
    | select(.event == "review_requested" and .requested_reviewer != null and .issue.number != ($pr | tonumber))
    | {login: .requested_reviewer.login, at: .created_at} ]
  as $requests
| [ $candidates | to_entries[]
    | .key as $i | .value as $login
    | { login: $login,
        i: $i,
        last: ([ $requests[] | select(.login == $login) | .at ] | max // "") } ]
| sort_by(.last, .i)
| (.[0].login // "")
