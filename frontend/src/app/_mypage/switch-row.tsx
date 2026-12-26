import { type ReactNode, useId } from "react";

/** 켜고 끄는 설정 한 줄 */
export function SwitchRow({
  label,
  description,
  on,
  onChange,
}: {
  label: string;
  description: ReactNode;
  on: boolean;
  onChange: (on: boolean) => void;
}) {
  const id = useId();
  return (
    <div className="list-row">
      <div className="grow">
        <b id={id}>{label}</b>
        <div className="text-sub" id={`${id}-hint`}>
          {description}
        </div>
      </div>
      <button
        type="button"
        className={`switch ${on ? "is-on" : ""}`}
        role="switch"
        aria-checked={on}
        aria-labelledby={id}
        aria-describedby={`${id}-hint`}
        onClick={() => onChange(!on)}
      />
    </div>
  );
}
