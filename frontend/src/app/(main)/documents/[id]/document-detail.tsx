"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useRef, useState } from "react";

import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { useSubmit } from "@/app/(auth)/_lib/use-submit";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { EmptyState } from "@/components/empty-state";
import { PageHead } from "@/components/page-head";
import { useToast } from "@/components/toast";
import { useCloseOnBack } from "@/components/use-close-on-back";
import { isSessionChanged } from "@/lib/auth/token";

import { analyzedAt } from "../../analyses/_lib/format";
import { retryServerError } from "../../jobs/_lib/api";
import { APPLICATION_STATUSES } from "../../jobs/_lib/format";
import { ReadingNote, useBaseReading } from "../_components/base-reading";
import { UploadDialog } from "../_components/upload-dialog";
import {
  asUser,
  deleteDocument,
  deleteVersion,
  type DocumentDetail,
  type DocumentVersion,
  fetchBaseDocuments,
  fetchStorage,
} from "../_lib/api";
import { DOC_TYPE_NAMES, fileSize, versionObject } from "../_lib/format";
import { useRefresh } from "../_lib/use-refresh";
import styles from "./document-detail.module.css";
import { type Pair, VersionCompare } from "./version-compare";

/** 문서 상세: 버전 기록, 버전 비교, 이 문서를 붙인 지원 */
export function DocumentDetailView({
  userId,
  document,
}: {
  userId: number;
  document: DocumentDetail;
}) {
  const { docType, name, versions, attachedApplications } = document;
  const toast = useToast();
  const [uploading, setUploading] = useState(false);
  /** 지울지 묻고 있는 것 */
  const [deleting, setDeleting] = useState<DocumentVersion | "document" | null>(null);
  const [pair, setPair] = useState<Pair | null>(null);
  const compareCard = useRef<HTMLDivElement>(null);
  const compareTitle = useRef<HTMLHeadingElement>(null);
  const reading = useBaseReading(userId);
  const remove = useDelete(userId, document, () => setDeleting(null));
  useCloseOnBack(uploading, () => setUploading(false));
  useCloseOnBack(deleting !== null && !remove.busy, () => setDeleting(null));

  // 내 문서와 같은 키라 받아 둔 것을 함께 쓴다.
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

  const typeName = DOC_TYPE_NAMES[docType];
  const isBase = versions.some((version) => version.isBase);
  const target = (version: DocumentVersion) =>
    docType === "ETC" ? null : { docType, documentName: name, version };
  // 이 종류의 베이스가 비어 있는데 읽고 있거나 읽은 버전이 있으면 확인으로 잇는다.
  const read = versions.find(({ review }) => review !== null);
  const waiting = docType !== "ETC" && bases && !bases[docType] && read ? target(read) : null;

  function compare(version: DocumentVersion) {
    const index = versions.indexOf(version);
    const older = versions[index + 1];
    // 가장 오래된 버전이면 바로 다음 버전과 견준다.
    setPair(
      older ? { from: older.id, to: version.id } : { from: version.id, to: versions[index - 1].id },
    );
    // 화면 낭독기도 비교로 옮겨 가게 한다.
    compareTitle.current?.focus({ preventScroll: true });
    compareCard.current?.scrollIntoView({ block: "nearest" });
  }

  function askDocument() {
    if (attachedApplications.length > 0) {
      toast("지원에 붙인 버전이 있어서 지울 수 없어요. 지원 상세에서 먼저 떼어 주세요");
    } else {
      setDeleting("document");
    }
  }

  function askVersion(version: DocumentVersion) {
    if (version.attachedCount > 0) {
      toast("지원에 붙인 버전이라 지울 수 없어요. 지원 상세에서 먼저 떼어 주세요");
    } else if (version.isBase) {
      toast("베이스 버전이라 지울 수 없어요. 다른 버전을 베이스로 정한 뒤 지워 주세요");
    } else {
      setDeleting(version);
    }
  }

  return (
    <>
      <div className={styles.text}>
        <PageHead
          title={name}
          description={`${typeName}${isBase ? ` · 베이스 ${typeName}` : ""} · 버전 ${versions.length}개`}
        >
          <Link href="/documents" className="btn">
            목록
          </Link>
          <button type="button" className="btn danger" onClick={askDocument}>
            문서 삭제
          </button>
          <button type="button" className="btn primary" onClick={() => setUploading(true)}>
            새 버전 올리기
          </button>
        </PageHead>
      </div>

      {waiting && <ReadingNote key={waiting.version.id} target={waiting} onOpen={reading.open} />}

      <div className="grid grid-2-1">
        <div className={`col ${styles.main}`}>
          <section className="card">
            <h2 className={styles.title}>버전 기록</h2>
            {versions.map((version, index) => {
              const choice = target(version);
              return (
                <VersionRow
                  key={version.id}
                  version={version}
                  latest={index === 0}
                  onBase={choice && !version.isBase ? () => reading.open(choice) : undefined}
                  onCompare={versions.length > 1 ? () => compare(version) : undefined}
                  onDelete={() => askVersion(version)}
                />
              );
            })}
          </section>
          <div ref={compareCard}>
            <VersionCompare
              titleRef={compareTitle}
              documentId={document.id}
              versions={versions}
              pair={pair}
              onPair={setPair}
            />
          </div>
        </div>
        <AttachedApplications applications={attachedApplications} />
      </div>

      {/* 열 때마다 새로 만들어 빈 창에서 시작한다. */}
      {uploading && (
        <UploadDialog
          userId={userId}
          storage={storage}
          into={document}
          onClose={() => setUploading(false)}
          onUploaded={() => setUploading(false)}
        />
      )}
      {deleting && (
        <ConfirmDialog
          open
          onClose={() => setDeleting(null)}
          {...question(deleting)}
          confirmLabel="삭제"
          pending={remove.busy}
          onConfirm={() => remove.submit(deleting)}
        />
      )}
      {reading.dialog}
    </>
  );

  function question(item: DocumentVersion | "document") {
    if (item !== "document") {
      return {
        title: `${versionObject(item.versionNo)} 지울까요?`,
        description:
          versions.length > 1
            ? "지우면 되돌릴 수 없어요. 다른 버전의 번호는 바뀌지 않아요."
            : "마지막 남은 버전이라 문서도 함께 지워져요.",
      };
    }
    return {
      title: "문서를 지울까요?",
      description: `버전 ${versions.length}개가 모두 지워지고 되돌릴 수 없어요.${isBase ? ` 베이스 ${typeName}도 비게 돼요.` : ""}`,
    };
  }
}

/** 문서나 버전을 지운다. 문서가 없어지면 목록으로 간다. */
function useDelete(userId: number, document: DocumentDetail, onDone: () => void) {
  const router = useRouter();
  const queryClient = useQueryClient();
  const refresh = useRefresh();
  const toast = useToast();

  /** 읽는 중이던 문서는 상세를 되풀이해 부른다. 목록으로 가기 전에 "없는 문서"가 보이지 않게 멈춘다. */
  async function stopPolling() {
    const queryKey = ["document", String(document.id)];
    await queryClient.cancelQueries({ queryKey });
    queryClient.setQueryData<DocumentDetail>(
      queryKey,
      (now) => now && { ...now, versions: now.versions.map((v) => ({ ...v, review: null })) },
    );
  }

  return useSubmit({
    send: (item: DocumentVersion | "document") => {
      // 기다리는 사이에 상세를 새로 받으면 버전 수가 바뀌므로 보낼 때 본다.
      const documentGone = item === "document" || document.versions.length === 1;
      return asUser(userId, async () => {
        if (item === "document") return { documentGone, ...(await deleteDocument(document.id)) };
        await deleteVersion(document.id, item.id);
        return { documentGone, clearedBaseType: null };
      });
    },
    onSuccess: ({ documentGone, clearedBaseType }, item) => {
      if (!documentGone && item !== "document") {
        void refresh();
        toast(`${versionObject(item.versionNo)} 지웠어요`);
        return;
      }
      void stopPolling();
      void refresh({ detail: false, base: clearedBaseType !== null });
      toast(
        clearedBaseType
          ? `문서를 지웠어요. 베이스 ${DOC_TYPE_NAMES[clearedBaseType]}가 비었으니 다시 정해 주세요`
          : "문서를 지웠어요",
      );
      router.replace("/documents");
    },
    onError: (error) => {
      if (isSessionChanged(error)) return;
      // 답만 못 받고 지워졌을 수 있다.
      void refresh();
      toast(errorMessage(error));
    },
    move: { onSuccess: onDone, onError: onDone },
  });
}

function VersionRow({
  version,
  latest,
  onBase,
  onCompare,
  onDelete,
}: {
  version: DocumentVersion;
  latest: boolean;
  /** 베이스로 정할 수 없으면 비운다. */
  onBase?: () => void;
  /** 견줄 버전이 없으면 비운다. */
  onCompare?: () => void;
  onDelete: () => void;
}) {
  const label = `v${version.versionNo}`;
  return (
    <div className={`list-row wrap ${styles.version}`}>
      <span className={latest ? "tag is-match" : "tag"}>{label}</span>
      <div className={`grow ${styles.text} ${styles.file}`}>
        <b>{version.fileName}</b>{" "}
        <span className="text-sub">
          {fileSize(version.sizeBytes)} · {analyzedAt(version.uploadedAt)}
        </span>
        {version.memo && <div className="text-sub">{version.memo}</div>}
        <div className={`tags ${styles.tags}`}>
          {version.isBase && <span className="tag is-outline">베이스</span>}
          {version.review?.status === "PROCESSING" && (
            <span className="tag is-outline">읽는 중</span>
          )}
          {version.extractFailed && <span className="tag is-missing">내용을 읽지 못한 파일</span>}
          {version.attachedCount > 0 && <span className="tag">지원에 붙임</span>}
        </div>
      </div>
      <span className={`row wrap ${styles.actions}`}>
        {onBase && (
          <button
            type="button"
            className="btn sm"
            aria-label={`${label} 베이스로 정하기`}
            onClick={onBase}
          >
            베이스로 정하기
          </button>
        )}
        <button
          type="button"
          className="btn sm"
          aria-label={`${label} 비교`}
          disabled={!onCompare}
          onClick={onCompare}
        >
          비교
        </button>
        <button
          type="button"
          className="btn sm danger"
          aria-label={`${label} 삭제`}
          onClick={onDelete}
        >
          삭제
        </button>
      </span>
    </div>
  );
}

function AttachedApplications({
  applications,
}: {
  applications: DocumentDetail["attachedApplications"];
}) {
  return (
    <section className="card">
      <h2 className={styles.title}>이 문서를 붙인 지원</h2>
      {applications.length === 0 && (
        <EmptyState
          title="아직 붙인 곳이 없어요"
          description="지원 상세의 붙인 문서에서 이 문서를 고를 수 있어요."
        />
      )}
      {applications.map(({ applicationId, companyName, postingTitle, versionNo, status }) => (
        <Link key={applicationId} className="list-row" href={`/applications/${applicationId}`}>
          <div className={`grow ${styles.text}`}>
            <b>
              {companyName} · {postingTitle}
            </b>
            <div className="text-sub">{versionObject(versionNo)} 붙였어요</div>
          </div>
          <span className={`status ${APPLICATION_STATUSES[status].tone}`}>
            {APPLICATION_STATUSES[status].name}
          </span>
        </Link>
      ))}
    </section>
  );
}
