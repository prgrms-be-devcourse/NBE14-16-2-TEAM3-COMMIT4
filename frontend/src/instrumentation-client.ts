import { startNavigation } from "@/lib/navigation-start";

export function onRouterTransitionStart(_url: string, type: "push" | "replace" | "traverse") {
  startNavigation(type);
}
