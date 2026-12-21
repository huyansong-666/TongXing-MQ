import Avatar from "@/components/common/Avatar";
import styles from "./UserBadge.module.css";

type UserBadgeProps = {
  name: string;
  alias?: string;
  avatarUrl?: string;
};

const UserBadge = ({ name, alias, avatarUrl }: UserBadgeProps) => {
  return (
    <div className={styles.badge}>
      <div className={styles.avatar}>
        <Avatar src={avatarUrl} name={name} className={styles.avatarImg} />
      </div>
      <div className={styles.meta}>
        <span className={styles.name}>{name}</span>
        {alias ? <span className={styles.alias}>{alias}</span> : null}
      </div>
    </div>
  );
};

export default UserBadge;
