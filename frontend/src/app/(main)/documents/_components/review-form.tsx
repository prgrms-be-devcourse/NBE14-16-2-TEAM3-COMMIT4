"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { type SyntheticEvent, useEffect, useRef, useState } from "react";

import { SubmitButton } from "@/app/(auth)/_components/submit-button";
import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { useSubmit } from "@/app/(auth)/_lib/use-submit";
import { Dialog } from "@/components/dialog";
import dialogStyles from "@/components/dialog.module.css";
import { useToast } from "@/components/toast";
import { ApiError } from "@/lib/api/client";
import { isSessionChanged, requireSameUser } from "@/lib/auth/token";

import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { WAIT_MS } from "../../jobs/_components/search-box";
import { fetchSkills, retryServerError } from "../../jobs/_lib/api";
import type { Reference } from "../../jobs/_lib/types";
import {
  asUser,
  type DocumentReview,
  fetchTalentTags,
  type Picked,
  type ReviewSkill,
  setBaseDocument,
  updateReview,
  writeReview,
} from "../_lib/api";
import { DOC_TYPE_NAMES } from "../_lib/format";
import { useRefresh } from "../_lib/use-refresh";
import type { ReadingTarget } from "./base-reading";
import styles from "./documents.module.css";

const toggled = (ids: number[], id: number) =>
  ids.includes(id) ? ids.filter((item) => item !== id) : [...ids, id];

/** 읽은 내용을 확인하고 고치는 창. 저장하면 그 버전이 베이스가 된다. `review`가 없으면 직접 고른다. */
export function ReviewForm({
  userId,
  target,
  review,
  description,
  onClose,
  onAlreadySaved,
}: {
  userId: number;
  target: ReadingTarget;
  review: DocumentReview | null;
  description: string;
  onClose: () => void;
  /** 직접 고른 것을 보냈는데 이 버전에 저장된 결과가 이미 있을 때 */
  onAlreadySaved?: () => void;
}) {
  const refresh = useRefresh();
  const toast = useToast();
  /** 보여 줄 기술. 빼도 다시 고를 수 있게 남겨 둔다. */
  const [skills, setSkills] = useState<ReviewSkill[]>(review?.skills ?? []);
  const [skillIds, setSkillIds] = useState(() => skills.map(({ id }) => id));
  const [tagIds, setTagIds] = useState(() => review?.talentTags.map(({ id }) => id) ?? []);
  const tags = useQuery({
    queryKey: ["talent-tags"],
    queryFn: ({ signal }) => fetchTalentTags(signal),
    retry: retryServerError,
  });
  const name = DOC_TYPE_NAMES[target.docType];

  /** 서버에 저장돼 있는 결과. 직접 고른 것도 한 번 저장했으면 다음부터는 고친다. */
  const stored = useRef(review);
  /** 이번에 누른 것이 저장까지는 됐는지 */
  const saved = useRef(false);

  const { submit, busy } = useSubmit({
    send: (picked: Picked) => {
      saved.current = false;
      return asUser(userId, async () => {
        const result = await (stored.current
          ? updateReview(stored.current, picked)
          : writeReview(target.version.id, picked));
        stored.current = result;
        saved.current = true;
        requireSameUser(userId);
        await setBaseDocument(target.docType, result.documentVersionId);
      });
    },
    onSuccess: () => {
      void refresh({ base: true });
      toast(`베이스 ${name}를 정했어요. 추천을 다시 계산해요`);
    },
    onError: (error) => {
      if (isSessionChanged(error)) return;
      void refresh({ base: true });
      if (error instanceof ApiError && error.code === "REVIEW_ALREADY_EXISTS") {
        toast("저장해 둔 내용이 있어서 불러왔어요. 확인해 주세요");
      } else if (saved.current && retryServerError(0, error)) {
        toast("내용은 저장했어요. 베이스로 정하지 못했으니 다시 눌러 주세요");
      } else {
        toast(errorMessage(error));
      }
    },
    move: {
      onSuccess: onClose,
      onError: (error) => {
        if (error instanceof ApiError && error.code === "REVIEW_ALREADY_EXISTS") onAlreadySaved?.();
      },
    },
  });

  function toggleSkill(skill: Reference) {
    if (!skills.some(({ id }) => id === skill.id)) {
      setSkills([...skills, { id: skill.id, name: skill.name, score: null }]);
    }
    setSkillIds(toggled(skillIds, skill.id));
  }

  function save(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    submit({
      skills: skills
        .filter(({ id }) => skillIds.includes(id))
        .map(({ id, score }) => ({ id, score })),
      talentTagIds: tagIds,
    });
  }

  return (
    <Dialog
      open
      onClose={onClose}
      dismissible={!busy}
      tag={`베이스 ${name}`}
      title={review ? "읽은 내용을 확인해 주세요" : "문서의 내용을 골라 주세요"}
    >
      <form className="col" onSubmit={save}>
        <p className="text-sub">{description}</p>
        <fieldset className="fieldset">
          <legend>기술</legend>
          <Chips items={skills} checked={skillIds} onToggle={toggleSkill} />
          <SkillSearch checked={skillIds} onToggle={toggleSkill} />
        </fieldset>
        <fieldset className="fieldset">
          <legend>
            인재상 꼬리표 <small>문서에서 드러나는 것</small>
          </legend>
          {tags.data ? (
            <Chips
              items={tags.data}
              checked={tagIds}
              onToggle={({ id }) => setTagIds(toggled(tagIds, id))}
            />
          ) : tags.error ? (
            <LoadFailed error={tags.error} onRetry={tags.refetch} />
          ) : (
            <Loading />
          )}
        </fieldset>
        <div className={`row ${dialogStyles.actions}`}>
          <SubmitButton busy={busy}>확인</SubmitButton>
        </div>
      </form>
    </Dialog>
  );
}

function Chips({
  items,
  checked,
  onToggle,
}: {
  items: Reference[];
  checked: number[];
  onToggle: (item: Reference) => void;
}) {
  return (
    <div className="tags">
      {items.map((item) => (
        <label key={item.id} className="chip">
          <input
            type="checkbox"
            checked={checked.includes(item.id)}
            onChange={() => onToggle(item)}
          />
          <span>{item.name}</span>
        </label>
      ))}
    </div>
  );
}

/** 문서에서 못 찾은 기술을 더한다. 기술이 300개쯤이라 다 늘어놓지 않고 찾은 것만 보여 준다. */
function SkillSearch({
  checked,
  onToggle,
}: {
  checked: number[];
  onToggle: (item: Reference) => void;
}) {
  const [text, setText] = useState("");
  const [keyword, setKeyword] = useState("");
  // 글자마다 부르지 않도록, 치기를 잠깐 멈춘 뒤의 값으로 찾는다.
  useEffect(() => {
    const timer = setTimeout(() => setKeyword(text.trim()), WAIT_MS);
    return () => clearTimeout(timer);
  }, [text]);
  const found = useQuery({
    queryKey: ["skills", keyword],
    queryFn: ({ signal }) => fetchSkills(keyword, signal),
    enabled: keyword !== "",
    placeholderData: keepPreviousData,
    retry: retryServerError,
  });
  // 앞선 검색 결과가 비어 있었으면 새 검색의 결과가 올 때까지 없다고 하지 않는다.
  const stale = found.isPlaceholderData || text.trim() !== keyword;

  return (
    <>
      <input
        type="search"
        className={styles.search}
        aria-label="기술 검색"
        placeholder="기술 이름으로 찾기"
        maxLength={100}
        value={text}
        onChange={(event) => setText(event.target.value)}
        // 찾다가 누른 Enter 로 저장되지 않게 한다.
        onKeyDown={(event) => event.key === "Enter" && event.preventDefault()}
      />
      {keyword && text.trim() && (
        <div className={styles.found}>
          {found.error ? (
            <LoadFailed error={found.error} onRetry={found.refetch} />
          ) : !found.data || (stale && found.data.length === 0) ? (
            <Loading />
          ) : found.data.length > 0 ? (
            <Chips items={found.data} checked={checked} onToggle={onToggle} />
          ) : (
            <p className="text-sub">찾는 기술이 없어요</p>
          )}
        </div>
      )}
    </>
  );
}
