import type { PostingDetail, Requirement } from "../_lib/types";

export const NOT_WRITTEN = "공고에 적혀 있지 않아요";

// 본문은 있는데 요건이 하나도 없을 때 정리 상태에 따라 알리는 말
const EMPTY_MESSAGES = {
  PENDING: "요건을 정리하고 있어요",
  FAILED: "요건을 정리하지 못했어요",
  DONE: NOT_WRITTEN,
};

/** 필수 요건, 우대사항, 인재상과 설명. 본문이 없을 때의 원문 안내는 원문 자리에서 한다. */
export function Requirements({ posting }: { posting: PostingDetail }) {
  const { required, preferred, talent } = posting.requirements;
  const description = posting.description?.trim() ? posting.description : null;
  const hasRequirements = required.length + preferred.length + talent.length > 0;

  return (
    <>
      {hasRequirements ? (
        <>
          <div className="grid grid-2">
            <RequirementList title="필수 요건" items={required} />
            <RequirementList title="우대사항" items={preferred} />
          </div>
          <section>
            <h3>인재상</h3>
            {talent.length > 0 ? (
              <div className="tags">
                {talent.map(({ id, content, talentTag }) => (
                  <span key={id} className="tag">
                    {talentTag?.name ?? content}
                  </span>
                ))}
              </div>
            ) : (
              <p className="text-sub">{NOT_WRITTEN}</p>
            )}
          </section>
        </>
      ) : (
        description && (
          <p className="text-sub">{EMPTY_MESSAGES[posting.requirementStatus ?? "DONE"]}</p>
        )
      )}
      {description && (
        <section>
          <h3>설명</h3>
          <p style={{ whiteSpace: "pre-wrap" }}>{description}</p>
        </section>
      )}
    </>
  );
}

function RequirementList({ title, items }: { title: string; items: Requirement[] }) {
  return (
    <section>
      <h3>{title}</h3>
      {items.length > 0 ? (
        items.map(({ id, content }) => (
          <div key={id} className="list-row">
            <span className="grow">{content}</span>
          </div>
        ))
      ) : (
        <p className="text-sub">{NOT_WRITTEN}</p>
      )}
    </section>
  );
}
