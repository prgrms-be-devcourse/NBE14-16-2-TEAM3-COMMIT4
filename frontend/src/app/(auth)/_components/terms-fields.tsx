import type { Agreements } from "../_lib/api";
import styles from "../auth.module.css";

export const NO_AGREEMENTS: Agreements = {
  service: false,
  privacy: false,
  recommendNotification: false,
};

const TERMS: { key: keyof Agreements; label: string }[] = [
  { key: "service", label: "[필수] 이용약관에 동의해요" },
  { key: "privacy", label: "[필수] 개인정보 수집·이용에 동의해요" },
  { key: "recommendNotification", label: "[선택] 추천 공고 알림을 받을게요" },
];

/** 약관 동의. 필수 약관에 동의해야 가입 버튼이 켜진다(`agreedToRequired`). */
export function TermsFields({
  value,
  onChange,
}: {
  value: Agreements;
  onChange: (value: Agreements) => void;
}) {
  return (
    <div className={`col ${styles.terms}`}>
      {TERMS.map(({ key, label }) => (
        <label key={key} className="check">
          <input
            type="checkbox"
            checked={value[key]}
            onChange={(event) => onChange({ ...value, [key]: event.target.checked })}
          />
          {label}
        </label>
      ))}
    </div>
  );
}

export function agreedToRequired({ service, privacy }: Agreements) {
  return service && privacy;
}
