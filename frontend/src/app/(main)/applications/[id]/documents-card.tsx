import { Lock } from "@/components/icons";

import { type ApplicationDetail, DOC_TYPES } from "../_lib/api";
import { DocumentSlot } from "./document-slot";

/** 붙인 문서 세 칸. 지원한 뒤에는 고치는 버튼을 숨긴다. */
export function DocumentsCard({
  application,
  userId,
}: {
  application: ApplicationDetail;
  userId: number;
}) {
  const { documents, documentsLocked } = application;
  return (
    <section className="card col" aria-label="붙인 문서">
      <div className="row between wrap">
        <h2>붙인 문서</h2>
        {documentsLocked && (
          <span className="row text-sub">
            <Lock title="고칠 수 없음" />
            지원한 공고라 고칠 수 없어요
          </span>
        )}
      </div>
      <div className="grid grid-3">
        {DOC_TYPES.map((docType) => (
          <DocumentSlot
            key={docType}
            applicationId={application.id}
            docType={docType}
            document={documents[docType]}
            locked={documentsLocked}
            userId={userId}
          />
        ))}
      </div>
      {documentsLocked && (
        <p className="hint">상태를 &apos;준비 중&apos;으로 되돌리면 다시 고칠 수 있어요.</p>
      )}
    </section>
  );
}
