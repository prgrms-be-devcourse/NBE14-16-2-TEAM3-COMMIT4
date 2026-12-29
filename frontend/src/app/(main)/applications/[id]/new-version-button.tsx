import { type SyntheticEvent, useState } from "react";

import { SubmitButton } from "@/app/(auth)/_components/submit-button";
import { Dialog } from "@/components/dialog";
import dialogStyles from "@/components/dialog.module.css";
import { useToast } from "@/components/toast";
import { useCloseOnBack } from "@/components/use-close-on-back";

import { DOC_TYPE_NAMES } from "../../analyses/_lib/format";
import type { DocType } from "../../analyses/_lib/types";
import { mayBeSaved } from "../../documents/_components/upload-dialog";
import { ACCEPT } from "../../documents/_lib/format";
import { type AttachedDocument, uploadApplicationVersion, type UploadedVersion } from "../_lib/api";
import styles from "./application-detail.module.css";
import { ApplyToBaseDialog } from "./apply-to-base-dialog";
import { MAY_BE_UPLOADED, useDocumentChange } from "./use-document-change";
import { usePickFile } from "./use-pick-file";

/**
 * 새 버전 올리기. 붙인 문서가 베이스면 이어서 베이스에도 반영할지 묻는다.
 *
 * 올리는 동안 창을 닫아도 물을 수 있도록 요청과 물을 버전을 창이 아니라 여기에 둔다.
 */
export function NewVersionButton({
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
  const [opened, setOpened] = useState(false);
  const [uploaded, setUploaded] = useState<UploadedVersion | null>(null);
  const close = () => setOpened(false);
  useCloseOnBack(opened, close);

  const { submit, busy } = useDocumentChange({
    userId,
    send: (form: FormData) => uploadApplicationVersion(applicationId, docType, form),
    onSuccess: (version) => {
      toast("새 버전을 올렸어요");
      close();
      if (version.askApplyToBase) setUploaded(version);
    },
    onError: (error) => {
      if (!mayBeSaved(error)) return false;
      toast(MAY_BE_UPLOADED);
      close();
      return true;
    },
  });

  return (
    <>
      <button type="button" className="btn sm" onClick={() => setOpened(true)}>
        새 버전 올리기
      </button>
      {opened && (
        <UploadVersionDialog
          typeName={DOC_TYPE_NAMES[docType]}
          nextVersionNo={(document.versions[0]?.versionNo ?? 1) + 1}
          busy={busy}
          onUpload={submit}
          onClose={close}
        />
      )}
      {uploaded && (
        <ApplyToBaseDialog
          versionId={uploaded.id}
          docType={docType}
          document={document}
          userId={userId}
          onClose={() => setUploaded(null)}
        />
      )}
    </>
  );
}

function UploadVersionDialog({
  typeName,
  nextVersionNo,
  busy,
  onUpload,
  onClose,
}: {
  typeName: string;
  nextVersionNo: number;
  busy: boolean;
  onUpload: (form: FormData) => void;
  onClose: () => void;
}) {
  const pickFile = usePickFile();

  function upload(event: SyntheticEvent<HTMLFormElement>) {
    event.preventDefault();
    onUpload(new FormData(event.currentTarget));
  }

  return (
    <Dialog open onClose={onClose} title={`${typeName} 새 버전 올리기`}>
      <form className={`col ${styles.dialog}`} onSubmit={upload}>
        <p className="text-sub">
          이 공고의 v{nextVersionNo}로 쌓여요. 내 문서의 원래 문서는 바뀌지 않아요.
        </p>
        <label className="field">
          파일
          <input type="file" name="file" required accept={ACCEPT} onChange={pickFile} />
          <span className="hint">PDF, Word, HTML, PowerPoint, 한 파일 30MB까지</span>
        </label>
        {busy && (
          <p className="text-sub" role="status">
            파일을 올리고 있어요. 닫아도 계속 올라가요
          </p>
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
