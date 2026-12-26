/** `ref`로 넘긴다. 창 안의 내용이 바뀔 때 누르던 버튼이 사라져 키보드 위치를 잃지 않게 한다. */
export const focusOnMount = (element: HTMLElement | null) => element?.focus();
