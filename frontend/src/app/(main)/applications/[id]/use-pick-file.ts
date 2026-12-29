import { useQuery } from "@tanstack/react-query";
import type { ChangeEvent } from "react";

import { useToast } from "@/components/toast";

import { fetchStorage } from "../../documents/_lib/api";
import { fileProblem } from "../../documents/_lib/format";
import { retryServerError } from "../../jobs/_lib/api";

/** 고른 파일을 돌려준다. 올릴 수 없는 파일이면 이유를 알리고 고른 것을 비운다. */
export function usePickFile() {
  const toast = useToast();
  const storage = useQuery({
    queryKey: ["documents", "storage"],
    queryFn: ({ signal }) => fetchStorage(signal),
    retry: retryServerError,
    staleTime: 0,
  }).data;

  return (event: ChangeEvent<HTMLInputElement>) => {
    const file = event.target.files?.[0];
    const problem = file && fileProblem(file, storage);
    if (!problem) return file;
    toast(problem);
    event.target.value = "";
  };
}
