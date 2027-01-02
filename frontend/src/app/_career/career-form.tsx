import { useIsMutating, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { type FormEvent, type ReactNode, useLayoutEffect, useState } from "react";

import { PaneState } from "@/app/_mypage/pane-state";
import { focusOnMount } from "@/app/_onboarding/focus-on-mount";
import { SubmitButton } from "@/app/(auth)/_components/submit-button";
import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { fetchRegions } from "@/app/(main)/jobs/_lib/api";
import { CAREER_RANGE_NAMES, JOB_CATEGORY_NAMES } from "@/app/(main)/jobs/_lib/format";
import type { CompanySize } from "@/app/(main)/jobs/_lib/types";
import dialogStyles from "@/components/dialog.module.css";
import { useToast } from "@/components/toast";
import { isSessionChanged } from "@/lib/auth/token";

import {
  type CareerProfile,
  careerProfileQuery,
  type CareerProfileRequest,
  type Education,
  refreshRecommendations,
  saveCareerProfile,
} from "./api";
import styles from "./career-form.module.css";
import { type PickedSkill, SkillPicker } from "./skill-picker";

type CareerRange = keyof typeof CAREER_RANGE_NAMES;

const EDUCATION_NAMES: Record<Education, string> = {
  HIGH: "고졸",
  ASSOCIATE: "전문학사",
  BACHELOR: "학사",
  MASTER: "석사",
  DOCTOR: "박사",
};
const COMPANY_SIZE_NAMES: Record<CompanySize, string> = {
  STARTUP: "스타트업",
  SMALL: "중소기업",
  MID: "중견기업",
  LARGE: "대기업",
  FOREIGN: "외국계",
};

/** 구간마다 서버에 보낼 경력 연수. 없는 경력을 있다고 하지 않게 가장 적은 해로 보낸다. */
const FIRST_YEAR: Record<CareerRange, number> = { NEW: 0, Y1_3: 1, Y4_6: 4, Y7_PLUS: 7 };

function careerRange(years: number): CareerRange {
  if (years >= 7) return "Y7_PLUS";
  if (years >= 4) return "Y4_6";
  return years >= 1 ? "Y1_3" : "NEW";
}

/** 양식에서 고른 값 */
type Draft = Omit<CareerProfileRequest, "skills"> & { skills: PickedSkill[] };

const toDraft = ({ skills, regions, ...profile }: CareerProfile): Draft => ({
  jobCategories: profile.jobCategories,
  careerYears: profile.careerYears,
  education: profile.education,
  companySizes: profile.companySizes,
  regionIds: regions.map(({ id }) => id),
  skills: skills.map((skill) => ({ ...skill, score: skill.score?.toString() ?? "" })),
});

const toRequest = ({ skills, ...draft }: Draft): CareerProfileRequest => ({
  ...draft,
  skills: skills.map(({ id, score }) => ({ id, score: score === "" ? null : Number(score) })),
});

/** 고른 순서와 상관없이 같은 값인지 */
const isSame = (a: Draft, b: Draft) => comparable(a) === comparable(b);
const comparable = (draft: Draft) =>
  JSON.stringify(toRequest(draft), (_, value) =>
    Array.isArray(value) ? value.map((item) => JSON.stringify(item)).sort() : value,
  );

/** 추천을 계산하는 데 꼭 있어야 하는 항목을 모두 골랐는지. 서버의 `careerProfileFilled`와 같은 기준이다. */
const isFilled = ({ jobCategories, careerYears, skills }: Draft) =>
  jobCategories.length > 0 && careerYears !== null && skills.length > 0;

const savingKey = (userId: number) => ["career-profile", userId, "save"];

/**
 * 양식을 채울 저장된 값.
 *
 * 저장하는 사이에 창을 닫았다 열었으면 그 저장이 끝난 뒤에 준다. 옛 값으로 채우면 다음 저장이 앞의 저장을 덮는다.
 * 이미 열려 있는 양식은 고친 값을 잃지 않게 그대로 둔다.
 */
export function useCareerProfile(userId: number) {
  const { data, error, refetch } = useQuery(careerProfileQuery(userId));
  const saving = useIsMutating({ mutationKey: savingKey(userId) }) > 0;
  const [waiting, setWaiting] = useState(saving);
  if (waiting && !saving) setWaiting(false);
  return waiting ? { profile: undefined, error: null, refetch } : { profile: data, error, refetch };
}

/** 커리어 정보 양식. 마이페이지와 시작하기가 함께 쓴다. */
export function CareerForm({
  userId,
  profile,
  onDirtyChange,
  onboarding,
}: {
  userId: number;
  /** 서버에 저장된 값 */
  profile: CareerProfile;
  /** 저장하지 않은 것이 생기거나 없어질 때 부른다. `useLeaveConfirm`의 것을 넘긴다. */
  onDirtyChange: (dirty: boolean) => void;
  /** 시작하기에서만 넘긴다. 추천에 필요한 항목을 모두 골라야 저장하고, 저장하면 `onDone`을 부른다. */
  onboarding?: { onBack: () => void; onDone: () => void };
}) {
  const queryClient = useQueryClient();
  const toast = useToast();
  // 고친 칸만 따로 둔다. 창을 연 뒤에 서버의 값이 늦게 와도 고치지 않은 칸은 새 값으로 보인다.
  const [edits, setEdits] = useState<Partial<Draft>>({});
  const saved = toDraft(profile);
  const draft: Draft = { ...saved, ...edits };
  const edit = (changed: Partial<Draft>) => setEdits((current) => ({ ...current, ...changed }));

  const regions = useQuery({
    queryKey: ["regions"],
    queryFn: ({ signal }) => fetchRegions(signal),
  });

  const mutationKey = savingKey(userId);
  const {
    mutate,
    isPending: busy,
    variables: sending,
  } = useMutation({
    mutationKey,
    mutationFn: (next: Draft) => saveCareerProfile(userId, toRequest(next)),
    // 기본값은 인터넷이 끊기면 멈췄다가 연결될 때 저절로 보낸다. 바로 실패를 알린다.
    networkMode: "always",
    onSuccess: async (data, sent) => {
      const { queryKey } = careerProfileQuery(userId);
      // 먼저 떠난 조회가 늦게 와서 옛 값으로 덮지 않게 한다.
      await queryClient.cancelQueries({ queryKey });
      queryClient.setQueryData(queryKey, data);
      // 기다리는 사이에 더 고친 칸은 그대로 둔다.
      setEdits((current) =>
        Object.fromEntries(
          Object.entries(current).filter(([key, value]) => sent[key as keyof Draft] !== value),
        ),
      );
      refreshRecommendations(queryClient);
      toast(
        isFilled(sent)
          ? "커리어 정보를 저장했어요. 추천을 다시 계산해요"
          : "저장했어요. 관심 직무, 연차, 스킬을 모두 골라야 추천을 볼 수 있어요",
      );
    },
    onError: (error) => {
      if (isSessionChanged(error)) {
        // 창이 닫히고 고른 것이 사라진다. 답만 못 받고 저장됐을 수도 있다.
        return toast("로그인이 끝나서 저장을 확인하지 못했어요. 다시 로그인해 확인해 주세요.");
      }
      toast(errorMessage(error));
      // 답만 못 받고 저장됐을 수 있어 서버의 값을 다시 읽는다. 고친 칸은 그대로 남는다.
      void queryClient.invalidateQueries({ queryKey: careerProfileQuery(userId).queryKey });
    },
  });

  // 저장 중에는 보낸 값과 견준다. 보낸 것은 창을 닫아도 저장된다.
  const dirty = !isSame(draft, busy && sending ? sending : saved);
  // `useEffect`로 알리면 고르자마자 Esc를 눌렀을 때 창이 아직 몰라서 묻지 않고 닫힌다.
  useLayoutEffect(() => {
    onDirtyChange(dirty);
    return () => onDirtyChange(false);
  }, [dirty, onDirtyChange]);

  function save(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (onboarding && !isFilled(draft)) return toast("관심 직무, 연차, 스킬을 골라 주세요");
    // `busy`는 조금 늦게 바뀌어서, 빠르게 두 번 누르는 것은 이것으로 막는다.
    if (queryClient.isMutating({ mutationKey })) return;
    // 기다리는 사이에 창을 닫았으면 `onDone`은 부르지 않는다.
    mutate(draft, { onSuccess: onboarding?.onDone });
  }

  return (
    <form className="col" onSubmit={save}>
      <Choices legend="관심 직무" hint="여러 개 고를 수 있어요">
        {options(JOB_CATEGORY_NAMES).map(([value, label], index) => (
          <Chip
            key={value}
            label={label}
            checked={draft.jobCategories.includes(value)}
            onChange={() => edit({ jobCategories: toggled(draft.jobCategories, value) })}
            focused={!!onboarding && index === 0}
          />
        ))}
      </Choices>
      <Choices legend="연차">
        {options(CAREER_RANGE_NAMES).map(([value, label]) => (
          <Chip
            key={value}
            name="careerRange"
            label={label}
            checked={draft.careerYears !== null && careerRange(draft.careerYears) === value}
            onChange={() => {
              // 저장된 연수와 같은 구간이면 그 연수를 그대로 둔다.
              const { careerYears } = saved;
              const same = careerYears !== null && careerRange(careerYears) === value;
              edit({ careerYears: same ? careerYears : FIRST_YEAR[value] });
            }}
          />
        ))}
      </Choices>
      <Choices legend="최종 학력">
        {options(EDUCATION_NAMES).map(([value, label]) => (
          <Chip
            key={value}
            name="education"
            label={label}
            checked={draft.education === value}
            onChange={() => edit({ education: value })}
          />
        ))}
      </Choices>
      <fieldset className="fieldset">
        <legend>내 스킬</legend>
        <SkillPicker picked={draft.skills} onChange={(skills) => edit({ skills })} />
      </fieldset>
      <Choices legend="기업 선호" hint="안 고르면 전체">
        {options(COMPANY_SIZE_NAMES).map(([value, label]) => (
          <Chip
            key={value}
            label={label}
            checked={draft.companySizes.includes(value)}
            onChange={() => edit({ companySizes: toggled(draft.companySizes, value) })}
          />
        ))}
      </Choices>
      <Choices legend="선호 지역" hint="안 고르면 전체">
        {regions.data ? (
          regions.data.map(({ id, name }) => (
            <Chip
              key={id}
              label={name}
              checked={draft.regionIds.includes(id)}
              onChange={() => edit({ regionIds: toggled(draft.regionIds, id) })}
            />
          ))
        ) : (
          <PaneState error={regions.error} onRetry={regions.refetch} />
        )}
      </Choices>
      {onboarding ? (
        <div className={`row ${styles.end}`}>
          <button
            type="button"
            className={`btn ${busy ? dialogStyles.waiting : ""}`}
            aria-disabled={busy}
            onClick={() => !busy && onboarding.onBack()}
          >
            이전
          </button>
          <SubmitButton busy={busy}>저장하기</SubmitButton>
        </div>
      ) : (
        <div className={styles.start}>
          <SubmitButton busy={busy}>저장</SubmitButton>
        </div>
      )}
    </form>
  );
}

const options = <Value extends string>(names: Record<Value, string>) =>
  Object.entries(names) as [Value, string][];

const toggled = <Value,>(values: Value[], value: Value) =>
  values.includes(value) ? values.filter((other) => other !== value) : [...values, value];

function Choices({
  legend,
  hint,
  children,
}: {
  legend: string;
  hint?: string;
  children: ReactNode;
}) {
  return (
    <fieldset className="fieldset">
      <legend>
        {legend} {hint && <small>{hint}</small>}
      </legend>
      <div className="tags">{children}</div>
    </fieldset>
  );
}

/** `name`을 넘기면 그 이름끼리 하나만 고른다. */
function Chip({
  name,
  label,
  checked,
  onChange,
  focused = false,
}: {
  name?: string;
  label: string;
  checked: boolean;
  onChange: () => void;
  /** 나타날 때 키보드 위치를 여기에 둘지 */
  focused?: boolean;
}) {
  return (
    <label className="chip">
      <input
        ref={focused ? focusOnMount : undefined}
        type={name ? "radio" : "checkbox"}
        name={name}
        checked={checked}
        onChange={onChange}
      />
      <span>{label}</span>
    </label>
  );
}
