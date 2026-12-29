"use client";

import { useQueryClient } from "@tanstack/react-query";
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

import { type Storage, uploadDocument } from "../_lib/api";
import { ACCEPT, DOC_TYPE_NAMES, DOC_TYPES, fileProblem, STORAGE_FULL } from "../_lib/format";
import styles from "./documents.module.css";

const MAY_BE_SAVED = "서버의 답을 받지 못했어요. 올라갔을 수 있으니 목록을 확인해 주세요.";

/** 보낸 뒤 답을 제대로 못 받아서 서버에 저장됐는지 알 수 없는 실패인지 */
export function mayBeSaved(error: unknown): error is ApiError {
  if (!(error instanceof ApiError) || isNotSent(error)) return false;
  return [0, 502, 504].includes(error.status) || error.code === "INVALID_RESPONSE";
}

/** 문서 추가 창. 올리는 동안 닫아도 이미 보낸 것은 끊지 않고 결과를 알린다. */
export function UploadDialog({
  userId,
  storage,
  onClose,
  onUploaded,
}: {
  userId: number;
  /** 지금까지 쓴 용량. 아직 모르면 비운다. */
  storage: Storage | undefined;
  onClose: () => void;
  onUploaded: () => void;
}) {
  const queryClient = useQueryClient();
  const toast = useToast();

  /** 답만 못 받고 저장은 됐을 수 있어서 실패해도 새로 받는다. */
  async function refresh() {
    // 처음 받는 중이면 `invalidateQueries`가 그 요청의 답을 그대로 쓰므로 먼저 취소한다.
    await queryClient.cancelQueries({ queryKey: ["documents"] });
    await queryClient.invalidateQueries({ queryKey: ["documents"] });
  }

  const { submit, busy } = useSubmit({
    send: async (form: FormData) => {
      try {
        // 토큰부터 준비한다. 여기서 실패하면 파일은 보내지도 않은 것이다.
        await getAccessToken();
        requireSameUser(userId);
        return await uploadDocument(form).catch((error) => {
          throw mayBeSaved(error) ? new ApiError(error.status, error.code, MAY_BE_SAVED) : error;
        });
      } finally {
        // 기다리는 사이에 회원이 바뀌었으면 결과를 새 회원에게 알리지 않는다.
        requireSameUser(userId);
      }
    },
    onSuccess: ({ version }) => {
      void refresh();
      toast(version.extractFailed ? "문서를 올렸어요. 내용은 읽지 못했어요" : "문서를 올렸어요");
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
    const name = String(form.get("name")).trim();
    if (!name) return toast("문서 이름을 입력해 주세요");
    form.set("name", name);
    submit(form);
  }

  return (
    <Dialog open onClose={onClose} title="문서 추가">
      <form className={`col ${styles.form}`} onSubmit={upload}>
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
            취소
          </button>
          <SubmitButton busy={busy}>올리기</SubmitButton>
        </div>
      </form>
    </Dialog>
  );
}
