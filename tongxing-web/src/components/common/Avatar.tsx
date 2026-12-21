import { useState } from "react";

type AvatarProps = {
  src?: string | null;
  name?: string;
  className?: string;
  fallbackClassName?: string;
  initials?: string;
};

export default function Avatar({ src, name, className, fallbackClassName, initials }: AvatarProps) {
  const [failedSrc, setFailedSrc] = useState<string | null>(null);
  const initial = initials ?? Array.from(name?.trim() ?? "")[0] ?? "同";
  if (!src || src === failedSrc) {
    return <span className={fallbackClassName} aria-hidden="true">{initial}</span>;
  }
  return <img src={src} alt={name ? name + "的头像" : "头像"} className={className}
    decoding="async" onError={() => setFailedSrc(src)} />;
}
