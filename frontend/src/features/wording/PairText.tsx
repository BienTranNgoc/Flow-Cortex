const ARROW = ' → ';

/** A Chinese phrase and its Vietnamese wording, each marked with its language. */
export function PairText({ zh, vi }: Readonly<{ zh: string; vi: string }>) {
  return (
    <>
      <span lang="zh-Hans">{zh}</span>
      {ARROW}
      <span lang="vi">{vi}</span>
    </>
  );
}
