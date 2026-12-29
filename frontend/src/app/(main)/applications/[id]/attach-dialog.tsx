import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { type ChangeEvent, type SyntheticEvent, useState } from "react";

import { SubmitButton } from "@/app/(auth)/_components/submit-button";
import { ConfirmDialog } from "@/components/confirm-dialog";
import { Dialog } from "@/components/dialog";
import dialogStyles from "@/components/dialog.module.css";
import { useToast } from "@/components/toast";

import { analyzedAt, DOC_TYPE_NAMES } from "../../analyses/_lib/format";
import type { DocType } from "../../analyses/_lib/types";
import { mayBeSaved } from "../../documents/_components/upload-dialog";
import { type DocumentSummary, fetchBaseDocuments, fetchDocuments } from "../../documents/_lib/api";
import { ACCEPT } from "../../documents/_lib/format";
import { LoadFailed, Loading } from "../../jobs/_components/load-state";
import { retryServerError } from "../../jobs/_lib/api";
import {
  type AttachedDocument,
  attachFile,
  attachVersion,
  fetchDocumentVersions,
} from "../_lib/api";
import styles from "./application-detail.module.css";
import { MAY_BE_UPLOADED, useDocumentChange } from "./use-document-change";
import { usePickFile } from "./use-pick-file";

type Choice = { versionId: number } | { form: FormData };

/** 문서를 붙이거나 바꾸는 창. 내 문서의 버전을 고르거나 새 파일을 올린다. */
export function AttachDialog({
  applicationId,
  docType,
  document,
  userId,
  onClose,
}: {
  applicationId: number;
  docType: DocType;
  /** 지금 붙어 있는 문서 */
  document: AttachedDocument | null;
  userId: number;
  onClose: () => void;
}) {
  const toast = useToast();
  const typeName = DOC_TYPE_NAMES[docType];
  /** 바꾸면 함께 지워지는 버전이 있어서 확인받는 중인 것 */
  const [asking, setAsking] = useState<Choice | null>(null);
  const lost = document?.versions.length ?? 0;

  const { submit, busy } = useDocumentChange({
    userId,
    send: async (choice: Choice) => {
      if ("versionId" in choice) {
        await attachVersion(applicationId, docType, choice.versionId);
        return `${typeName}를 붙였어요`;
      }
      const { version } = await attachFile(applicationId, docType, choice.form);
      const attached = `${typeName}를 올려서 붙였어요`;
      return version.extractFailed ? `${attached}. 내용은 읽지 못했어요` : attached;
    },
    onSuccess: toast,
    onError: (error) => {
      if (!mayBeSaved(error)) return false;
      toast(MAY_BE_UPLOADED);
      onClose();
      return true;
    },
    move: { onSuccess: onClose },
  });

  const choose = (choice: Choice) => (lost > 0 ? setAsking(choice) : submit(choice));

  return (
    <>
      <Dialog open onClose={onClose} title={`${typeName} ${document ? "바꾸기" : "추가"}`}>
        <div className={`col ${styles.dialog}`}>
          <p className="text-sub">내 문서에서 버전을 고르거나 새 파일을 올려요.</p>
          <MyDocuments
            docType={docType}
            currentVersionId={document?.sourceVersion.id ?? null}
            busy={busy}
            onChoose={(versionId) => choose({ versionId })}
          />
          <NewFile typeName={typeName} busy={busy} onChoose={(form) => choose({ form })} />
          <div className={`row ${dialogStyles.actions}`}>
            <button type="button" className="btn" onClick={onClose}>
              취소
            </button>
          </div>
        </div>
      </Dialog>
      <ConfirmDialog
        open={asking !== null}
        onClose={() => setAsking(null)}
        title={`${typeName}를 바꿀까요?`}
        description={`이 공고에서 고친 버전 ${lost}개도 함께 지워져요. 내 문서의 파일은 그대로예요.`}
        confirmLabel="바꾸기"
        onConfirm={() => {
          if (asking) submit(asking);
          setAsking(null);
        }}
      />
    </>
  );
}

type Choosing = {
  /** 지금 붙어 있어서 다시 고를 수 없는 버전 */
  currentVersionId: number | null;
  busy: boolean;
  onChoose: (versionId: number) => void;
};

type Version = { id: number; versionNo: number; fileName: string; uploadedAt: string };

type MyDocumentSummary = Pick<DocumentSummary, "id" | "name" | "versionCount"> & {
  latestVersion: Version;
  /** 베이스로 정한 버전. 최신 버전이 아닐 수 있다. */
  baseVersionNo?: number;
};

/** 이 종류의 베이스 문서. 정하지 않았으면 null 이다. */
async function fetchBase(docType: DocType, signal: AbortSignal): Promise<MyDocumentSummary | null> {
  const base = (await fetchBaseDocuments(signal))[docType];
  if (!base) return null;
  const { name, versions } = await fetchDocumentVersions(base.documentId, signal);
  return {
    id: base.documentId,
    name,
    latestVersion: versions[0],
    versionCount: versions.length,
    baseVersionNo: base.versionNo,
  };
}

function MyDocuments({ docType, ...choosing }: { docType: DocType } & Choosing) {
  // 내 문서 화면의 목록과 같은 조건이라 받아 둔 것을 함께 쓴다.
  const list = useInfiniteQuery({
    queryKey: ["documents", "list", docType, ""],
    queryFn: ({ pageParam, signal }) => fetchDocuments(docType, "", pageParam, signal),
    initialPageParam: "",
    getNextPageParam: (page) => page.nextCursor,
    retry: retryServerError,
    staleTime: 0,
  });
  const received = list.data?.pages.flatMap((page) => page.items) ?? [];
  // 목록은 어느 버전이 베이스인지 주지 않아서 따로 조회한다.
  const { data, isSuccess, isFetchedAfterMount } = useQuery({
    queryKey: ["documents", "base", docType],
    queryFn: ({ signal }) => fetchBase(docType, signal),
    retry: retryServerError,
    staleTime: 0,
  });

  if (!list.data) {
    return list.error ? <LoadFailed error={list.error} onRetry={list.refetch} /> : <Loading />;
  }
  // 서버는 최근에 올린 순으로 줘서, 베이스가 아직 받지 않은 쪽에 있을 수 있다.
  const baseMissing = list.hasNextPage && !received.some(({ isBase }) => isBase);
  // 고르려는 순간 베이스가 끼어들어 목록이 밀리지 않게 기다린다. 실패한 뒤 다시 불러올 때는 보던 목록을 남긴다.
  if (baseMissing && !isFetchedAfterMount) return <Loading />;

  // 전에 받아 둔 베이스는 그새 바뀌었을 수 있어서, 창을 연 뒤 조회에 성공한 것만 쓴다.
  const base = isSuccess && isFetchedAfterMount ? data : null;
  // 목록에도 있는 문서면 최신 버전은 목록의 것을 쓴다.
  const documents: MyDocumentSummary[] = base
    ? [
        { ...base, ...received.find(({ id }) => id === base.id) },
        ...received.filter(({ id }) => id !== base.id),
      ]
    : received.sort((a, b) => Number(b.isBase) - Number(a.isBase));
  if (documents.length === 0) {
    return (
      <p className="note">올려 둔 {DOC_TYPE_NAMES[docType]}가 없어요. 새 파일을 올려 주세요.</p>
    );
  }
  return (
    <>
      {documents.map((document) => (
        <MyDocument key={document.id} document={document} {...choosing} />
      ))}
      {list.hasNextPage && (
        <button
          type="button"
          className="btn sm"
          disabled={list.isFetching}
          onClick={() => list.fetchNextPage()}
        >
          {list.isFetchNextPageError ? "다시 시도" : "더 보기"}
        </button>
      )}
    </>
  );
}

/** 문서 하나. 최신 버전을 바로 고르고, 앞선 버전은 펼쳐서 고른다. */
function MyDocument({ document, ...choosing }: { document: MyDocumentSummary } & Choosing) {
  const { id, name, latestVersion, versionCount, baseVersionNo } = document;
  const [opened, setOpened] = useState(false);
  const older = useQuery({
    queryKey: ["document", String(id)],
    queryFn: ({ signal }) => fetchDocumentVersions(id, signal),
    enabled: opened,
    retry: retryServerError,
    staleTime: 0,
  });

  return (
    <>
      <VersionChoice
        name={name}
        baseVersionNo={baseVersionNo}
        version={latestVersion}
        {...choosing}
      />
      {versionCount > 1 && !opened && (
        <div>
          <button type="button" className="btn sm" onClick={() => setOpened(true)}>
            앞선 버전 보기
          </button>
        </div>
      )}
      {opened &&
        (older.data ? (
          older.data.versions
            .filter((version) => version.id !== latestVersion.id)
            .map((version) => (
              <VersionChoice
                key={version.id}
                name={name}
                baseVersionNo={version.versionNo === baseVersionNo ? baseVersionNo : undefined}
                version={version}
                {...choosing}
              />
            ))
        ) : older.error ? (
          <LoadFailed error={older.error} onRetry={older.refetch} />
        ) : (
          <Loading />
        ))}
    </>
  );
}

function VersionChoice({
  name,
  baseVersionNo,
  version,
  currentVersionId,
  busy,
  onChoose,
}: {
  name: string;
  baseVersionNo?: number;
  version: Version;
} & Choosing) {
  const current = version.id === currentVersionId;
  return (
    <button
      type="button"
      className={`option-card ${styles.choice}`}
      disabled={current || busy}
      onClick={() => onChoose(version.id)}
    >
      <span className="row wrap">
        <b>
          {name} v{version.versionNo}
        </b>
        {baseVersionNo && <span className="tag is-outline">베이스 v{baseVersionNo}</span>}
        {current && <span className="tag is-match">지금 붙인 버전</span>}
      </span>
      <span className="text-sub">{version.fileName}</span>
      <span className="hint">{analyzedAt(version.uploadedAt)}</span>
    </button>
  );
}

const MAX_NAME = 100;

/** 새 파일 올리기. 파일을 고르면 그 이름으로 문서 이름을 채운다. */
function NewFile({
  typeName,
  busy,
  onChoose,
}: {
  typeName: string;
  busy: boolean;
  onChoose: (form: FormData) => void;
}) {
  const toast = useToast();
  const [name, setName] = useState<string | null>(null);
  const pickFile = usePickFile();

  function pick(event: ChangeEvent<HTMLInputElement>) {
    const file = pickFile(event);
    setName(file ? file.name.replace(/\.[^.]+$/, "").slice(0, MAX_NAME) : null);
  }

  function upload(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const trimmed = String(form.get("name")).trim();
    if (!trimmed) return toast("문서 이름을 입력해 주세요");
    form.set("name", trimmed);
    onChoose(form);
  }

  return (
    <form className="col" onSubmit={upload}>
      <label className="field">
        새 파일 올리기
        <input type="file" name="file" required accept={ACCEPT} onChange={pick} />
        <span className="hint">
          내 문서에 새 {typeName}로 올리고 이 지원에 붙여요. PDF, Word, HTML, PowerPoint, 30MB까지
        </span>
      </label>
      {name !== null && (
        <>
          <label className="field">
            문서 이름
            <input
              type="text"
              name="name"
              required
              maxLength={MAX_NAME}
              readOnly={busy}
              value={name}
              onChange={(event) => setName(event.target.value)}
            />
          </label>
          {busy && (
            <p className="text-sub" role="status">
              파일을 올리고 있어요. 닫아도 계속 올라가요
            </p>
          )}
          <div className={`row ${dialogStyles.actions}`}>
            <SubmitButton busy={busy}>올려서 붙이기</SubmitButton>
          </div>
        </>
      )}
    </form>
  );
}
