import { DOC_TYPE_NAMES as BASE_TYPE_NAMES } from "../../analyses/_lib/format";
import type { DocType, Storage } from "./api";

export const DOC_TYPE_NAMES: Record<DocType, string> = { ...BASE_TYPE_NAMES, ETC: "기타" };

export const DOC_TYPES = Object.keys(DOC_TYPE_NAMES) as DocType[];

/** "v1을", "v2를" */
export function versionObject(versionNo: number) {
  return `v${versionNo}${[2, 4, 5, 9].includes(versionNo % 10) ? "를" : "을"}`;
}

const MB = 1024 * 1024;

/** "2.7MB", "200MB". 1MB보다 작으면 "35KB" */
export function fileSize(bytes: number) {
  const kb = Math.ceil(bytes / 1024);
  return kb < 1024 ? `${kb}KB` : `${Number((bytes / MB).toFixed(1))}MB`;
}

const MAX_FILE_BYTES = 30 * MB;

/** 서버가 받는 확장자. 내용까지 맞는지는 서버가 본다. */
const EXTENSIONS = [".pdf", ".doc", ".docx", ".html", ".htm", ".ppt", ".pptx"];
export const ACCEPT = EXTENSIONS.join(",");

export const STORAGE_FULL = "보관함 200MB를 넘어요. 내 문서에서 지울 문서를 골라 주세요";

/** 올릴 수 없는 파일이면 그 이유. 쓴 용량을 아직 모르면 한도는 서버가 본다. */
export function fileProblem(file: File, storage: Storage | undefined) {
  const name = file.name.toLowerCase();
  if (!EXTENSIONS.some((extension) => name.endsWith(extension))) {
    return "PDF, Word, HTML, PowerPoint 파일만 올릴 수 있어요";
  }
  if (file.size === 0) return "빈 파일은 올릴 수 없어요";
  if (file.size > MAX_FILE_BYTES) return "한 파일은 30MB까지 올릴 수 있어요";
  if (storage && storage.usedBytes + file.size > storage.limitBytes) return STORAGE_FULL;
  return null;
}
