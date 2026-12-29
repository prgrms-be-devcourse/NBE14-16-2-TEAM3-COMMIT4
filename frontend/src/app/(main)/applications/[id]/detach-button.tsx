import { useState } from "react";

import { ConfirmDialog } from "@/components/confirm-dialog";
import { useToast } from "@/components/toast";
import { useCloseOnBack } from "@/components/use-close-on-back";

import { DOC_TYPE_NAMES } from "../../analyses/_lib/format";
import type { DocType } from "../../analyses/_lib/types";
import { type AttachedDocument, detachDocument } from "../_lib/api";
import { useDocumentChange } from "./use-document-change";

/** 문서 떼기. 함께 지워지는 버전이 있을 때만 먼저 묻는다. */
export function DetachButton({
  applicationId,
  docType,
  document,
  userId,
}: {
  applicationId: number;
  docType: DocType;
  document: AttachedDocument;
  userId: number;
}) {
  const toast = useToast();
  const typeName = DOC_TYPE_NAMES[docType];
  const lost = document.versions.length;
  const [asking, setAsking] = useState(false);
  const close = () => setAsking(false);
  useCloseOnBack(asking, close);

  const { submit, busy } = useDocumentChange({
    userId,
    send: () => detachDocument(applicationId, docType),
    onSuccess: () => toast(`${typeName}를 뗐어요`),
    move: { onSuccess: close },
  });

  return (
    <>
      <button
        type="button"
        className="btn sm"
        onClick={() => (lost > 0 ? setAsking(true) : submit(undefined))}
      >
        떼기
      </button>
      <ConfirmDialog
        open={asking}
        onClose={close}
        title={`${typeName}를 뗄까요?`}
        description={`이 공고에서 고친 버전 ${lost}개도 함께 지워져요. 내 문서의 파일은 그대로예요.`}
        confirmLabel="떼기"
        pending={busy}
        onConfirm={() => submit(undefined)}
      />
    </>
  );
}
