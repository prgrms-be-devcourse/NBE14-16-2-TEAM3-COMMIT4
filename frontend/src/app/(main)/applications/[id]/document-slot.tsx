import Link from "next/link";
import { useState } from "react";

import { useCloseOnBack } from "@/components/use-close-on-back";

import { analyzedAt, DOC_TYPE_NAMES } from "../../analyses/_lib/format";
import type { DocType } from "../../analyses/_lib/types";
import type { AttachedDocument } from "../_lib/api";
import styles from "./application-detail.module.css";
import { AttachDialog } from "./attach-dialog";
import { DetachButton } from "./detach-button";
import { NewVersionButton } from "./new-version-button";
import { applicationVersionFile, sourceVersionFile, useDownload } from "./use-download";

/** 문서 칸 하나. 시작한 버전(v1)과 이 공고에서 쌓은 버전을 함께 보여 준다. */
export function DocumentSlot({
  applicationId,
  docType,
  document,
  locked,
  userId,
}: {
  applicationId: number;
  docType: DocType;
  document: AttachedDocument | null;
  locked: boolean;
  userId: number;
}) {
  const typeName = DOC_TYPE_NAMES[docType];
  const [attaching, setAttaching] = useState(false);
  const close = () => setAttaching(false);
  useCloseOnBack(attaching, close);
  const target = { applicationId, docType, userId };

  return (
    <div className="slot" role="group" aria-label={typeName}>
      <div className="row between wrap">
        <b>{typeName}</b>
        <span className="text-sub">
          {document ? `${typeName} v${document.sourceVersion.versionNo}에서 시작` : "없음"}
        </span>
      </div>
      {document && (
        <>
          <Link href={`/documents/${document.documentId}`}>
            <b>{document.documentName}</b>
          </Link>
          <Versions typeName={typeName} document={document} userId={userId} />
        </>
      )}
      {!locked && (
        <div className={`row wrap ${styles.actions}`}>
          <button type="button" className="btn sm" onClick={() => setAttaching(true)}>
            {document ? "바꾸기" : `${typeName} 추가`}
          </button>
          {document && (
            <>
              <DetachButton {...target} document={document} />
              <NewVersionButton {...target} document={document} />
            </>
          )}
        </div>
      )}
      {/* 열 때마다 새로 만들어 빈 창에서 시작한다. */}
      {!locked && attaching && <AttachDialog {...target} document={document} onClose={close} />}
    </div>
  );
}

function Versions({
  typeName,
  document,
  userId,
}: {
  typeName: string;
  document: AttachedDocument;
  userId: number;
}) {
  const { versions } = document;
  const { submit } = useDownload(userId);
  // 서버는 v2 부터 주므로 내 문서에서 고른 파일을 v1 로 맨 아래에 둔다.
  const rows = [
    ...versions.map((version) => ({
      versionNo: version.versionNo,
      fileName: version.fileName,
      uploadedAt: version.uploadedAt,
      read: () => applicationVersionFile(version),
    })),
    {
      versionNo: 1,
      fileName: "처음 붙인 파일",
      uploadedAt: null,
      read: () => sourceVersionFile(document),
    },
  ];

  return (
    <div role="list">
      {rows.map(({ versionNo, fileName, uploadedAt, read }, index) => (
        <div key={versionNo} className="list-row wrap" role="listitem">
          <b>v{versionNo}</b>
          <div className={`grow ${styles.file}`}>
            {fileName}
            {uploadedAt && <div className="hint">{analyzedAt(uploadedAt)}</div>}
          </div>
          {index === 0 && <span className="tag is-match">최신</span>}
          <button
            type="button"
            className="btn sm"
            aria-label={`${typeName} v${versionNo} 파일 받기`}
            onClick={() => submit(read)}
          >
            받기
          </button>
        </div>
      ))}
    </div>
  );
}
