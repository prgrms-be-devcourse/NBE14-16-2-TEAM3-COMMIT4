/** 서버가 받는 번호와 같다. 010과, 아직 남아 있는 옛 번호(011, 016~019) */
const PHONE_NUMBER = /^(010\d{8}|01[16-9]\d{7,8})$/;

/** 숫자만 남긴다. 자동 완성이 넣는 `+82 10-1234-5678`도 받는다. 휴대폰 번호가 아니면 null */
export function toPhoneNumber(typed: string): string | null {
  const phoneNumber = typed.replace(/[\s-]/g, "").replace(/^\+820?/, "0");
  return PHONE_NUMBER.test(phoneNumber) ? phoneNumber : null;
}

/** 서버가 주는 모양: `010-1234-5678` */
export const formatPhoneNumber = (phoneNumber: string) =>
  phoneNumber.replace(/^(\d{3})(\d+)(\d{4})$/, "$1-$2-$3");
