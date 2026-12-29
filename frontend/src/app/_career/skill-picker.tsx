import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useEffect, useRef, useState } from "react";

import { PaneState } from "@/app/_mypage/pane-state";
import { WAIT_MS } from "@/app/(main)/jobs/_components/search-box";
import { fetchSkills } from "@/app/(main)/jobs/_lib/api";
import toastStyles from "@/components/toast.module.css";

import type { Skill } from "./api";
import styles from "./career-form.module.css";

/** 고른 스킬. 점수는 칸에 친 글자 그대로 둔다. */
export type PickedSkill = Skill & { score: string };

/**
 * 스킬 고르기. 스킬이 300개가 넘어 다 늘어놓지 않고, 고른 것과 찾은 것만 보여 준다.
 * 공고 화면의 기술 조건처럼 서버에서 찾는다. 서버는 '자바' 같은 다른 이름으로도 찾는다.
 */
export function SkillPicker({
  picked,
  onChange,
}: {
  picked: PickedSkill[];
  onChange: (picked: PickedSkill[]) => void;
}) {
  const [text, setText] = useState("");
  const [keyword, setKeyword] = useState("");
  const search = useRef<HTMLInputElement>(null);

  useEffect(() => {
    const timer = setTimeout(() => setKeyword(text.trim()), WAIT_MS);
    return () => clearTimeout(timer);
  }, [text]);

  const found = useQuery({
    queryKey: ["skills", keyword],
    // 공고 화면의 타입에는 만점이 없지만 같은 응답에 들어 있다.
    queryFn: ({ signal }) => fetchSkills(keyword, signal) as Promise<Skill[]>,
    enabled: keyword !== "",
    placeholderData: keepPreviousData,
  });
  // 앞선 검색 결과가 비어 있었으면 새 검색의 결과가 올 때까지 없다고 하지 않는다.
  const stale = found.isPlaceholderData || text.trim() !== keyword;

  const results = found.error || (stale && !found.data?.length) ? undefined : found.data;
  const none = text.trim() !== "" && results?.length === 0;

  const remove = (id: number) => onChange(picked.filter((skill) => skill.id !== id));
  const toggle = ({ id, name, maxScore }: Skill) =>
    picked.some((skill) => skill.id === id)
      ? remove(id)
      : onChange([...picked, { id, name, maxScore, score: "" }]);

  return (
    <>
      {picked.length > 0 && (
        <div className="filter-chips">
          {picked.map(({ id, name }) => (
            <button
              key={id}
              type="button"
              className="filter-chip"
              aria-label={`${name} 빼기`}
              onClick={({ currentTarget: { nextElementSibling, previousElementSibling } }) => {
                // 누른 버튼이 사라져 키보드 위치를 잃지 않게 옆의 스킬로 옮긴다. 검색칸으로 옮기면 휴대폰에서
                // 뺄 때마다 자판이 올라오므로, 마지막 스킬을 뺐을 때만 그렇게 한다.
                const neighbor = nextElementSibling ?? previousElementSibling ?? search.current;
                (neighbor as HTMLElement).focus();
                remove(id);
              }}
            >
              {name}
              <i aria-hidden="true">✕</i>
            </button>
          ))}
        </div>
      )}
      {picked.map(
        ({ id, name, maxScore, score }) =>
          maxScore !== null && (
            <label key={id} className={`field ${styles.score}`}>
              <span>
                {name} 점수 <small>{maxScore}점 만점. 비워도 돼요</small>
              </span>
              <input
                type="number"
                min={0}
                max={maxScore}
                step={1}
                value={score}
                onChange={(event) =>
                  onChange(
                    picked.map((skill) =>
                      skill.id === id ? { ...skill, score: event.target.value } : skill,
                    ),
                  )
                }
              />
            </label>
          ),
      )}
      <input
        ref={search}
        // 검색칸(`search`)은 테두리가 없어서 흰 창 위에서 보이지 않는다.
        type="text"
        aria-label="스킬 검색"
        placeholder="스킬 이름으로 찾기"
        autoComplete="off"
        maxLength={100}
        value={text}
        onChange={(event) => setText(event.target.value)}
        // 찾다가 누른 Enter로 양식을 저장하지 않는다.
        onKeyDown={(event) => event.key === "Enter" && event.preventDefault()}
      />
      {/* 글이 바뀔 때 화면 낭독기가 읽도록 늘 그려 둔다. 찾은 개수는 화면에 보이지 않는다. */}
      <p role="status" className={none ? `text-sub ${styles.none}` : toastStyles.announce}>
        {none
          ? "찾는 스킬이 없어요"
          : text.trim() !== "" && !stale && results && `스킬 ${results.length}개를 찾았어요`}
      </p>
      {text.trim() !== "" && !none && (
        <div className={styles.found} role="group" aria-label="찾은 스킬">
          {results ? (
            <div className="tags">
              {results.map((skill) => (
                <label key={skill.id} className="chip">
                  <input
                    type="checkbox"
                    checked={picked.some(({ id }) => id === skill.id)}
                    onChange={() => toggle(skill)}
                  />
                  <span>{skill.name}</span>
                </label>
              ))}
            </div>
          ) : (
            <PaneState error={found.error} onRetry={found.refetch} />
          )}
        </div>
      )}
    </>
  );
}
