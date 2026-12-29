"use client";

import { keepPreviousData, useInfiniteQuery, useQuery } from "@tanstack/react-query";
import Link from "next/link";
import { useEffect, useState } from "react";

import { EmptyState } from "@/components/empty-state";
import { PageHead } from "@/components/page-head";
import { useCloseOnBack } from "@/components/use-close-on-back";
import { useSession } from "@/lib/auth/session";

import { analyzedAt } from "../../analyses/_lib/format";
import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { WAIT_MS } from "../../jobs/_components/search-box";
import { retryServerError } from "../../jobs/_lib/api";
import {
  type DocType,
  type DocumentSummary,
  fetchBaseDocuments,
  fetchDocuments,
  fetchStorage,
} from "../_lib/api";
import { DOC_TYPE_NAMES, DOC_TYPES, fileSize } from "../_lib/format";
import { ReadingNote, type ReadingTarget, useBaseReading } from "./base-reading";
import styles from "./documents.module.css";
import { UploadDialog } from "./upload-dialog";

/** 내 문서 화면. 로그인한 뒤에만 그린다. */
export function Documents() {
  const { user } = useSession();
  // 회원이 바뀌면 새로 그려 앞사람의 검색어와 열어 둔 창을 남기지 않는다.
  return user && <DocumentList key={user.id} userId={user.id} />;
}

function DocumentList({ userId }: { userId: number }) {
  const [docType, setDocType] = useState<DocType | null>(null);
  const [text, setText] = useState("");
  const [keyword, setKeyword] = useState("");
  const [uploading, setUploading] = useState(false);
  const closeUpload = () => setUploading(false);
  useCloseOnBack(uploading, closeUpload);
  /** 이 화면에서 올려 AI 가 읽기 시작한 첫 문서들 */
  const [firstDocuments, setFirstDocuments] = useState<ReadingTarget[]>([]);
  const reading = useBaseReading(userId);

  // 글자마다 부르지 않도록, 치기를 잠깐 멈춘 뒤의 값으로 찾는다.
  useEffect(() => {
    const timer = setTimeout(() => setKeyword(text.trim()), WAIT_MS);
    return () => clearTimeout(timer);
  }, [text]);

  // 문서가 바뀌면 셋을 함께 새로 받도록 키를 "documents"로 시작한다.
  const storage = useQuery({
    queryKey: ["documents", "storage"],
    queryFn: ({ signal }) => fetchStorage(signal),
    retry: retryServerError,
    staleTime: 0,
  }).data;
  const bases = useQuery({
    queryKey: ["documents", "bases"],
    queryFn: ({ signal }) => fetchBaseDocuments(signal),
    retry: retryServerError,
    staleTime: 0,
  }).data;
  const list = useInfiniteQuery({
    queryKey: ["documents", "list", docType, keyword],
    queryFn: ({ pageParam, signal }) => fetchDocuments(docType, keyword, pageParam, signal),
    initialPageParam: "",
    getNextPageParam: (page) => page.nextCursor,
    // 탭의 개수는 조건과 상관없어서, 새 조건의 답을 기다리는 동안에도 앞의 것을 보여 준다.
    placeholderData: keepPreviousData,
    retry: retryServerError,
    staleTime: 0,
  });
  // 다른 탭을 못 읽어도 탭의 개수는 마지막으로 받은 것을 둔다.
  const received = list.data?.pages.at(-1)?.countsByType;
  const [counts, setCounts] = useState(received);
  if (received && received !== counts) setCounts(received);

  /** 방금 올린 문서가 보이도록 조건을 푼다. */
  function showUploaded() {
    closeUpload();
    setDocType(null);
    setText("");
    setKeyword("");
  }

  return (
    <>
      <PageHead
        title="내 문서"
        description={
          <>
            이력서, 포트폴리오, 자기소개서를 버전별로 보관해요.
            {storage && ` ${fileSize(storage.limitBytes)} 중 ${fileSize(storage.usedBytes)} 사용`}
          </>
        }
      >
        <button type="button" className="btn primary" onClick={() => setUploading(true)}>
          문서 추가
        </button>
      </PageHead>

      {/* 베이스를 정했으면 할 일이 끝난 것이다. */}
      {firstDocuments
        .filter(({ docType }) => !bases?.[docType])
        .map((target) => (
          <ReadingNote key={target.version.id} target={target} onOpen={reading.open} />
        ))}

      <div className={`segmented ${styles.tabs}`}>
        {[null, ...DOC_TYPES].map((type) => (
          <button
            key={type ?? "ALL"}
            type="button"
            className={type === docType ? "is-on" : undefined}
            aria-pressed={type === docType}
            onClick={() => setDocType(type)}
          >
            {type ? DOC_TYPE_NAMES[type] : "전체"} {counts?.[type ?? "ALL"]}
          </button>
        ))}
      </div>
      <input
        type="search"
        className={styles.search}
        aria-label="문서 검색"
        placeholder="문서 이름, 메모, 내용으로 검색"
        maxLength={100}
        value={text}
        onChange={(event) => setText(event.target.value)}
      />

      {results()}

      {/* 열 때마다 새로 만들어 빈 창에서 시작한다. */}
      {uploading && (
        <UploadDialog
          userId={userId}
          storage={storage}
          onClose={closeUpload}
          onUploaded={showUploaded}
          onReading={(target) => setFirstDocuments((targets) => [...targets, target])}
        />
      )}
      {reading.dialog}
    </>
  );

  function results() {
    // 새 조건의 답을 기다리는 동안 들고 있는 것은 이전 조건의 결과다.
    if (!list.data || list.isPlaceholderData) {
      return list.error ? <LoadFailed error={list.error} onRetry={list.refetch} /> : <Loading />;
    }

    const items = list.data.pages.flatMap((page) => page.items);
    if (items.length === 0) {
      return (
        <div className={`card ${styles.card}`}>
          {keyword ? (
            <EmptyState
              title={`'${keyword}'가 들어간 문서가 없어요`}
              description="문서 이름, 메모, 내용으로 찾아요."
            />
          ) : (
            <EmptyState
              title={
                docType
                  ? `올린 ${DOC_TYPE_NAMES[docType]} 문서가 없어요`
                  : "아직 올린 문서가 없어요"
              }
              description="이력서를 올리면 공고와 비교하고 추천 공고를 볼 수 있어요."
            >
              <button type="button" className="btn sm" onClick={() => setUploading(true)}>
                문서 추가
              </button>
            </EmptyState>
          )}
        </div>
      );
    }

    return (
      <>
        <div className="grid grid-2">
          {items.map((item) => {
            const base = item.docType === "ETC" ? null : bases?.[item.docType];
            return (
              <DocumentCard
                key={item.id}
                document={item}
                baseVersionNo={base?.documentId === item.id ? base.versionNo : null}
              />
            );
          })}
        </div>
        {list.hasNextPage && (
          <div className="more">
            {/* 실패하면 받은 목록은 두고 같은 자리에서 다시 부른다. 목록을 다시 읽는 중에 누르면
                그 읽기가 취소돼 새 문서가 빠지므로 막는다. */}
            <button
              type="button"
              className="btn"
              disabled={list.isFetching}
              onClick={() => list.fetchNextPage()}
            >
              {list.isFetchNextPageError ? "다시 시도" : "더 보기"}
            </button>
          </div>
        )}
      </>
    );
  }
}

function DocumentCard({
  document,
  baseVersionNo,
}: {
  document: DocumentSummary;
  /** 베이스로 정한 버전. 베이스가 아니거나 아직 모르면 null */
  baseVersionNo: number | null;
}) {
  const { id, docType, name, isBase, latestVersion, versionCount } = document;
  return (
    <Link href={`/documents/${id}`} className={`card col ${styles.card}`}>
      <div className="row between">
        <span className={`row ${styles.kinds}`}>
          <span className="tag">{DOC_TYPE_NAMES[docType]}</span>
          {isBase && (
            <span className="tag is-outline">베이스{baseVersionNo && ` v${baseVersionNo}`}</span>
          )}
        </span>
        <span className="tag is-match">v{latestVersion.versionNo}</span>
      </div>
      <div>
        <h2>{name}</h2>
        <div className="text-sub">
          {latestVersion.fileName} · {analyzedAt(latestVersion.uploadedAt)}
        </div>
      </div>
      <div className="text-sub">
        버전 {versionCount}개 · 지원 {document.attachedApplicationCount}곳에 붙임
        {latestVersion.extractFailed && " · 내용을 읽지 못한 파일"}
      </div>
    </Link>
  );
}
