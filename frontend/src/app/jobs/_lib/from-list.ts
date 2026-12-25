// 목록에서 눌러 연 공고. 상세의 '목록'이 뒤로 갈지 정한다. 새로 고치면 잊는다.
let opened: number | null = null;

export function markOpenedFromList(id: number) {
  opened = id;
}

export function wasOpenedFromList(id: number) {
  return opened === id;
}
