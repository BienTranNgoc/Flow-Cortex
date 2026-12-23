import { useMemberAvatar } from './useCommunity';

interface MemberAvatarProps {
  readonly username: string;
  readonly name: string;
  readonly hasAvatar: boolean;
  readonly large?: boolean;
}

function initialsOf(name: string, username: string): string {
  const parts = name.trim().split(/\s+/).filter(Boolean);
  if (parts.length === 0) return username.slice(0, 2).toUpperCase();
  const letters =
    parts.length === 1 ? [...parts[0]!].slice(0, 2) : [[...parts[0]!][0], [...parts[1]!][0]];
  return letters.join('').toUpperCase();
}

/** Decorative: the name always stands beside it. Initials show until, or instead of, the image. */
export function MemberAvatar({ username, name, hasAvatar, large = false }: MemberAvatarProps) {
  const url = useMemberAvatar(username, hasAvatar);
  return (
    <span
      className={large ? 'community-avatar community-avatar--large' : 'community-avatar'}
      aria-hidden="true"
    >
      {url ? <img src={url} alt="" /> : initialsOf(name, username)}
    </span>
  );
}
