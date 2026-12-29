"use client";

import type { ChangeEvent, SyntheticEvent } from "react";

import { SubmitButton } from "@/app/(auth)/_components/submit-button";
import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { useSubmit } from "@/app/(auth)/_lib/use-submit";
import { Dialog } from "@/components/dialog";
import dialogStyles from "@/components/dialog.module.css";
import { useToast } from "@/components/toast";
import { ApiError } from "@/lib/api/client";
import { isNotSent } from "@/lib/api/request";
import { getAccessToken, isSessionChanged, requireSameUser } from "@/lib/auth/token";

import {
  type BaseDocType,
  type DocumentDetail,
  type Storage,
  uploadDocument,
  uploadVersion,
} from "../_lib/api";
import { ACCEPT, DOC_TYPE_NAMES, DOC_TYPES, fileProblem, STORAGE_FULL } from "../_lib/format";
import { useRefresh } from "../_lib/use-refresh";
import type { ReadingTarget } from "./base-reading";
import styles from "./documents.module.css";

const mayBeSavedMessage = (place: string) =>
  `서버의 답을 받지 못했어요. 올라갔을 수 있으니 ${place} 확인해 주세요.`;

/** 보낸 뒤 답을 제대로 못 받아서 서버에 저장됐는지 알 수 없는 실패인지 */
export function mayBeSaved(error: unknown): error is ApiError {
  if (!(error instanceof ApiError) || isNotSent(error)) return false;
  return [0, 502, 504].includes(error.status) || error.code === "INVALID_RESPONSE";
}

/** 문서 추가 창. `into`를 주면 그 문서의 새 버전 올리기 창이다. 올리는 동안 닫아도 이미 보낸 것은 끊지 않고 결과를 알린다. */
export function UploadDialog({
  userId,
  storage,
  into,
  onClose,
  onUploaded,
  onReading,
}: {
  userId: number;
  /** 지금까지 쓴 용량. 아직 모르면 비운다. */
  storage: Storage | undefined;
  onClose: () => void;
  /** 새 버전을 쌓을 문서. 없으면 새 문서를 만든다. */
  into?: Pick<DocumentDetail, "id" | "name" | "docType">;
  onUploaded: () => void;
  /** 첫 문서라서 서버가 AI 검토를 시작했을 때 부른다. 창을 닫은 뒤에도 부른다. */
  onReading?: (target: ReadingTarget) => void;
}) {
  const refresh = useRefresh();
  const toast = useToast();

  async function send(form: FormData) {
    if (into) return { version: await uploadVersion(into.id, form), reviewStatus: null };
    return uploadDocument(form);
  }

  const { submit, busy } = useSubmit({
    send: async (form: FormData) => {
      try {
        // 토큰부터 준비한다. 여기서 실패하면 파일은 보내지도 않은 것이다.
        await getAccessToken();
        requireSameUser(userId);
        return await send(form).catch((error) => {
          if (!mayBeSaved(error)) throw error;
          const place = into ? "버전 기록을" : "목록을";
          throw new ApiError(error.status, error.code, mayBeSavedMessage(place));
        });
      } finally {
        // 기다리는 사이에 회원이 바뀌었으면 결과를 새 회원에게 알리지 않는다.
        requireSameUser(userId);
      }
    },
    // 답만 못 받고 저장은 됐을 수 있어서 실패해도 새로 받는다.
    onSuccess: ({ version, reviewStatus }, form) => {
      void refresh();
      const uploaded = into ? `v${version.versionNo}로 올렸어요` : "문서를 올렸어요";
      if (reviewStatus !== "PROCESSING") {
        toast(version.extractFailed ? `${uploaded}. 내용은 읽지 못했어요` : uploaded);
        return;
      }
      const docType = form.get("docType") as BaseDocType;
      toast(`${uploaded}. AI가 ${DOC_TYPE_NAMES[docType]}를 읽기 시작했어요`);
      onReading?.({
        docType,
        documentName: String(form.get("name")),
        version: { ...version, review: { id: null, status: reviewStatus } },
      });
    },
    onError: (error) => {
      if (isSessionChanged(error)) return;
      void refresh();
      const full = error instanceof ApiError && error.code === "STORAGE_LIMIT_EXCEEDED";
      toast(full ? STORAGE_FULL : errorMessage(error));
    },
    move: { onSuccess: onUploaded },
  });

  function checkFile(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    const problem = file && fileProblem(file, storage);
    if (!problem) return;
    toast(problem);
    event.target.value = "";
  }

  function upload(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    if (into) return submit(form);
    const name = String(form.get("name")).trim();
    if (!name) return toast("문서 이름을 입력해 주세요");
    form.set("name", name);
    submit(form);
  }

  return (
    <Dialog open onClose={onClose} title={into ? `'${into.name}' 새 버전 올리기` : "문서 추가"}>
      <form className={`col ${styles.form}`} onSubmit={upload}>
        {into ? (
          <p className="text-sub">
            <span className="tag">{DOC_TYPE_NAMES[into.docType]}</span> 새 버전으로 쌓여요. 이전
            버전은 그대로 남고, 베이스는 바뀌지 않아요.
          </p>
        ) : (
          <>
            <fieldset className="fieldset">
              <legend>문서 종류</legend>
              <div className="tags">
                {DOC_TYPES.map((type) => (
                  <label key={type} className="chip">
                    <input
                      type="radio"
                      name="docType"
                      value={type}
                      defaultChecked={type === DOC_TYPES[0]}
                    />
                    <span>{DOC_TYPE_NAMES[type]}</span>
                  </label>
                ))}
              </div>
            </fieldset>
            <label className="field">
              문서 이름
              <input
                type="text"
                name="name"
                required
                maxLength={100}
                readOnly={busy}
                placeholder="예: 백엔드 이력서"
              />
            </label>
          </>
        )}
        <label className="field">
          파일
          <input type="file" name="file" required accept={ACCEPT} onChange={checkFile} />
          <span className="hint">PDF, Word, HTML, PowerPoint · 한 파일 30MB까지</span>
        </label>
        <label className="field">
          메모 <small>선택</small>
          <input
            type="text"
            name="memo"
            maxLength={500}
            readOnly={busy}
            placeholder="예: 팀 프로젝트 경험 추가"
          />
        </label>
        {busy && (
          <div role="status">
            <div className="spinner" aria-hidden="true" />
            <p className="text-sub">파일을 올리고 있어요</p>
            <p className="text-sub">닫아도 계속 올라가요</p>
          </div>
        )}
        <div className={`row ${dialogStyles.actions}`}>
          <button type="button" className="btn" onClick={onClose}>
            {busy ? "닫기" : "취소"}
          </button>
          <SubmitButton busy={busy}>올리기</SubmitButton>
        </div>
      </form>
    </Dialog>
  );
}
