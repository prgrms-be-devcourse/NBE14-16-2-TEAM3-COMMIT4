import { errorMessage } from "@/app/(auth)/_lib/error-message";
import { useSubmit } from "@/app/(auth)/_lib/use-submit";
import { useToast } from "@/components/toast";
import { getAccessToken, isSessionChanged, requireSameUser } from "@/lib/auth/token";

import {
  type AttachedDocument,
  fetchApplicationVersionFile,
  fetchDocumentVersionFile,
  fetchDocumentVersions,
} from "../_lib/api";

type Download = { name: string; content: Blob };

/** 브라우저가 파일을 다 옮겨 적기 전에 주소를 없애지 않도록 기다리는 시간 */
const KEEP_URL_MS = 40_000;

function save({ name, content }: Download) {
  const link = document.createElement("a");
  link.href = URL.createObjectURL(content);
  link.download = name;
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), KEEP_URL_MS);
}

/** 이 공고에서 올린 버전. 파일 이름은 지원 상세가 준다. */
export async function applicationVersionFile(
  version: AttachedDocument["versions"][number],
): Promise<Download> {
  return { name: version.fileName, content: await fetchApplicationVersionFile(version.id) };
}

/** 내 문서에서 고른 v1. 지원 상세에는 파일 이름이 없어서 문서에서 찾는다. */
export async function sourceVersionFile(document: AttachedDocument): Promise<Download> {
  const { documentId, documentName, sourceVersion } = document;
  const [{ versions }, content] = await Promise.all([
    fetchDocumentVersions(documentId),
    fetchDocumentVersionFile(sourceVersion.id),
  ]);
  const source = versions.find(({ id }) => id === sourceVersion.id);
  return { name: source?.fileName ?? documentName, content };
}

/** 파일을 받아 저장한다. 받는 동안 다시 누르면 무시한다. */
export function useDownload(userId: number) {
  const toast = useToast();
  return useSubmit({
    send: async (read: () => Promise<Download>) => {
      await getAccessToken();
      requireSameUser(userId);
      const file = await read();
      requireSameUser(userId);
      return file;
    },
    onSuccess: save,
    onError: (error) => {
      if (!isSessionChanged(error)) toast(errorMessage(error));
    },
  });
}
