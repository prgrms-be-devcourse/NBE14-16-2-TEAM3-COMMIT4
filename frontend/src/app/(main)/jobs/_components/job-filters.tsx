"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { type ReactNode, useEffect, useRef, useState } from "react";

import { fetchRegions, fetchSkills } from "../_lib/api";
import { CAREER_RANGE_NAMES, JOB_CATEGORY_NAMES } from "../_lib/format";
import type { Reference } from "../_lib/types";
import styles from "./job-filters.module.css";
import { LoadFailed, Loading } from "./load-state";
import { WAIT_MS } from "./search-box";

type Option = { value: string; label: string };

const toOptions = (names: Record<string, string>) =>
  Object.entries(names).map(([value, label]) => ({ value, label }));

const fromReferences = (items: Reference[] = []) =>
  items.map(({ id, name }) => ({ value: String(id), label: name }));

/**
 * 조건 메뉴, 마감 공고 숨기기, 고른 조건 칩.
 *
 * @param query 지금 목록을 부르는 조건(API 이름)
 * @param change 주소의 조건을 바꾼다
 * @param children 메뉴 왼쪽에 둘 것(보기 고르기)
 */
export function JobFilters({
  query,
  change,
  children,
}: {
  query: URLSearchParams;
  change: (edit: (params: URLSearchParams) => void) => void;
  children: ReactNode;
}) {
  const [open, setOpen] = useState<string | null>(null);
  const [skillKeyword, setSkillKeyword] = useState("");
  // 글자마다 부르지 않도록, 치기를 잠깐 멈춘 뒤의 값으로 부른다.
  const [sentKeyword, setSentKeyword] = useState("");
  const bar = useRef<HTMLDivElement>(null);
  const opener = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    if (!open) {
      return;
    }
    const closeByKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") {
        setOpen(null);
        // 초점이 있던 칸이 사라지므로 열었던 버튼으로 돌려놓는다.
        opener.current?.focus();
      }
    };
    const closeOutside = (event: PointerEvent) =>
      !bar.current?.contains(event.target as Node) && setOpen(null);
    document.addEventListener("keydown", closeByKey);
    document.addEventListener("pointerdown", closeOutside);
    return () => {
      document.removeEventListener("keydown", closeByKey);
      document.removeEventListener("pointerdown", closeOutside);
    };
  }, [open]);

  useEffect(() => {
    const timer = setTimeout(() => setSentKeyword(skillKeyword), WAIT_MS);
    return () => clearTimeout(timer);
  }, [skillKeyword]);

  const selectedRegions = query.getAll("regionIds");
  const selectedSkills = query.getAll("skillIds");

  // 보기 목록은 메뉴를 열거나 고른 칩의 이름이 필요할 때 받는다.
  const regions = useQuery({
    queryKey: ["regions"],
    queryFn: ({ signal }) => fetchRegions(signal),
    enabled: open === "region" || selectedRegions.length > 0,
  });
  const skills = useQuery({
    queryKey: ["skills", ""],
    queryFn: ({ signal }) => fetchSkills("", signal),
    enabled: open === "skill" || selectedSkills.length > 0,
  });
  const foundSkills = useQuery({
    queryKey: ["skills", sentKeyword],
    queryFn: ({ signal }) => fetchSkills(sentKeyword, signal),
    enabled: open === "skill",
    placeholderData: keepPreviousData,
  });

  // key 는 주소의 이름, api 는 목록 API 의 이름이다.
  const filters: {
    key: string;
    api: string;
    title: string;
    options: Option[];
    names?: Option[];
  }[] = [
    { key: "career", api: "careerRanges", title: "경력", options: toOptions(CAREER_RANGE_NAMES) },
    { key: "region", api: "regionIds", title: "지역", options: fromReferences(regions.data) },
    {
      key: "skill",
      api: "skillIds",
      title: "기술",
      options: fromReferences(foundSkills.data),
      names: fromReferences(skills.data),
    },
    { key: "job", api: "jobCategories", title: "직무", options: toOptions(JOB_CATEGORY_NAMES) },
  ];

  function toggle(key: string, value: string) {
    change((params) => {
      const values = params.getAll(key);
      const next = values.includes(value)
        ? values.filter((item) => item !== value)
        : [...values, value];
      params.delete(key);
      next.forEach((item) => params.append(key, item));
    });
  }

  const chips = filters.flatMap(({ key, api, title, options, names = options }) =>
    query.getAll(api).map((value) => ({
      key,
      value,
      title,
      label: names.find((option) => option.value === value)?.label,
    })),
  );
  const hideClosed = query.get("hideClosed") !== "false";
  // 추천 공고는 접수 중인 것만 나와서 숨기기를 눌러도 같고, 담은 공고는 마감한 것도 모두 보여 준다.
  const canHideClosed = !query.has("view");
  const menu = filters.find((filter) => filter.key === open);
  // 서버에서 받는 보기는 지역과 기술이다.
  const source = open === "region" ? regions : open === "skill" ? foundSkills : null;
  // 앞선 검색 결과가 비어 있었으면 새 검색의 결과가 올 때까지 없다고 하지 않는다.
  const stale =
    source?.isPlaceholderData || (menu?.key === "skill" && skillKeyword !== sentKeyword);
  const loading = source?.isPending || (stale && menu?.options.length === 0);

  return (
    <>
      <div ref={bar} className={`row wrap filter-bar ${styles.bar}`}>
        {children}
        <span className={`row wrap ${styles.buttons}`}>
          {filters.map(({ key, api, title }) => (
            <button
              key={key}
              type="button"
              className="btn sm"
              aria-expanded={open === key}
              onClick={(event) => {
                opener.current = event.currentTarget;
                setOpen(open === key ? null : key);
              }}
            >
              {title} {query.getAll(api).length || ""} ▾
            </button>
          ))}
        </span>
        {menu && (
          <div
            className={`filter-menu ${styles.menu}`}
            role="group"
            aria-label={`${menu.title} 고르기`}
          >
            {menu.key === "skill" && (
              <input
                type="search"
                aria-label="기술 검색"
                placeholder="기술 이름으로 찾기"
                maxLength={100}
                value={skillKeyword}
                onChange={(event) => setSkillKeyword(event.target.value)}
              />
            )}
            {source?.error ? (
              <LoadFailed error={source.error} onRetry={source.refetch} />
            ) : loading ? (
              <Loading />
            ) : menu.key === "skill" && menu.options.length === 0 ? (
              <p className="text-sub">찾는 기술이 없어요</p>
            ) : (
              <div className="tags">
                {menu.options.map(({ value, label }) => (
                  <label key={value} className="chip">
                    <input
                      type="checkbox"
                      checked={query.getAll(menu.api).includes(value)}
                      onChange={() => toggle(menu.key, value)}
                    />
                    <span>{label}</span>
                  </label>
                ))}
              </div>
            )}
          </div>
        )}
        <span className="grow" />
        {canHideClosed && (
          <div className="row">
            <span className="text-sub" id="hide-closed">
              마감 공고 숨기기
            </span>
            <button
              type="button"
              className={hideClosed ? "switch is-on" : "switch"}
              role="switch"
              aria-checked={hideClosed}
              aria-labelledby="hide-closed"
              onClick={() =>
                change((params) =>
                  hideClosed ? params.set("closed", "1") : params.delete("closed"),
                )
              }
            />
          </div>
        )}
      </div>

      {chips.length > 0 && (
        <div className="filter-chips">
          {chips.map(({ key, value, title, label }) => (
            <button
              key={`${key}:${value}`}
              type="button"
              className="filter-chip"
              aria-label={`${title} ${label ?? ""} 빼기`}
              onClick={() => toggle(key, value)}
            >
              {label ?? title}
              <i aria-hidden="true">✕</i>
            </button>
          ))}
          <button
            type="button"
            className="btn sm"
            onClick={() => change((params) => filters.forEach(({ key }) => params.delete(key)))}
          >
            모두 지우기
          </button>
        </div>
      )}
    </>
  );
}
