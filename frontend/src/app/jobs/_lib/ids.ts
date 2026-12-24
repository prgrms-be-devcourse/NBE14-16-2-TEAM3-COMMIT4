// 서버의 id 는 Long 이라 그보다 큰 값은 400 이 된다.
const MAX_ID = BigInt("9223372036854775807");

export const isId = (value: string) => /^[1-9]\d{0,18}$/.test(value) && BigInt(value) <= MAX_ID;
