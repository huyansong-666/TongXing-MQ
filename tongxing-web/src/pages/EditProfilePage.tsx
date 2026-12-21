import Avatar from "@/components/common/Avatar";
import { useEffect, useMemo, useRef, useState } from "react";
import AppLayout from "@/components/layout/AppLayout";
import MainHeader from "@/components/layout/MainHeader";
import SectionHeader from "@/components/common/SectionHeader";
import TagInput from "@/components/common/TagInput";
import AuthStatus from "@/features/auth/AuthStatus";
import { useAuth } from "@/context/AuthContext";
import { profileService } from "@/services/profileService";
import { ApiError } from "@/services/apiClient";
import { authService } from "@/services/authService";
import type { Gender, ProfileUpdateRequest } from "@/types/profile";
import styles from "./EditProfilePage.module.css";
import { useNavigate } from "react-router-dom";

// 性别文本输入，仅允许“男/女”

const EditProfilePage = () => {
  const { user, tokens, /* refresh, logout, */ reloadUser } = useAuth();
  const navigate = useNavigate();
  const displayName = useMemo(
    () => user?.nickname ?? user?.phone ?? user?.email ?? "同行用户",
    [user]
  );

  const [nickname, setNickname] = useState<string>(user?.nickname ?? "");
  const [bio, setBio] = useState<string>(user?.bio ?? "");
  const [zgId, setZgId] = useState<string>(user?.zhId ?? "");
  const [genderText, setGenderText] = useState<string>("");
  const [genderError, setGenderError] = useState<string>("");
  const [birthday, setBirthday] = useState<string>(user?.birthday ?? "");
  const [school, setSchool] = useState<string>(user?.school ?? "");
  const [phone, setPhone] = useState<string>(user?.phone ?? "");
  const [skills, setSkills] = useState<string[]>(user?.skills ?? []);
  const [isSaving, setIsSaving] = useState<boolean>(false);
  const [saveMessage, setSaveMessage] = useState<string>("");
  const [uploading, setUploading] = useState<boolean>(false);
  const [avatarUrl, setAvatarUrl] = useState<string | null>(user?.avatar ?? null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);
  // 页面加载时的快照：保存时只提交"真的改过"的字段（PATCH 的正确语义），
  // 这样历史数据里不合规的值（例如带中文的旧同行号）不会因为整表单回传而被校验拒绝。
  const baselineRef = useRef({
    nickname: user?.nickname ?? "",
    bio: user?.bio ?? "",
    zgId: user?.zhId ?? "",
    gender: "" as Gender | "",
    birthday: user?.birthday ?? "",
    school: user?.school ?? "",
    skills: (user?.skills ?? []) as string[]
  });

  const onAvatarFileChange = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    setUploading(true);
    setSaveMessage("");
    try {
      const result = await profileService.uploadAvatar(file);
      setAvatarUrl(result.avatar || null);
      setSaveMessage("头像已更新");
      // 同步更新全局用户信息，刷新右上角头像
      try {
        await reloadUser?.();
      } catch {}
    } catch (error) {
      console.error(error);
      setSaveMessage(error instanceof ApiError ? error.message : "头像上传失败，请稍后重试");
    } finally {
      setUploading(false);
      if (fileInputRef.current) fileInputRef.current.value = "";
    }
  };

  const onAvatarClick = () => {
    fileInputRef.current?.click();
  };

  const onSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setIsSaving(true);
    setSaveMessage("");
    const base = baselineRef.current;
    const payload: ProfileUpdateRequest = {};

    // 逐字段与快照比对，只有变化才提交；空值校验只对"用户填了但为空"的昵称生效
    const nextNickname = nickname.trim();
    if (nextNickname !== base.nickname) payload.nickname = nextNickname;
    const nextBio = bio.trim();
    if (nextBio !== base.bio) payload.bio = nextBio;
    const nextZgId = zgId.trim();
    if (nextZgId !== base.zgId) payload.zgId = nextZgId;
    const genderNormalized: Gender | "" =
      genderText === "男" ? "MALE" : genderText === "女" ? "FEMALE" : "";
    if (genderNormalized && genderNormalized !== base.gender) payload.gender = genderNormalized;
    const nextBirthday = birthday.trim();
    // 生日为空时不提交：后端 LocalDate 不接受空串，且 PATCH 语义里 null 表示"不改"
    if (nextBirthday && nextBirthday !== base.birthday) payload.birthday = nextBirthday;
    const nextSchool = school.trim();
    if (nextSchool !== base.school) payload.school = nextSchool;
    const nextTagJson = JSON.stringify(skills);
    if (nextTagJson !== JSON.stringify(base.skills)) payload.tagJson = nextTagJson;
    // 手机号是账号标识，后端 PATCH 不接受修改，这里不再提交

    if (Object.keys(payload).length === 0) {
      setSaveMessage("资料没有改动");
      setIsSaving(false);
      return;
    }

    try {
      await profileService.update(payload);
      setSaveMessage("资料已保存");
      // 保存成功后，同步更新全局用户信息，返回“我的”页面可立即看到最新数据
      try {
        await reloadUser?.();
      } catch {}
      baselineRef.current = {
        nickname: nextNickname,
        bio: nextBio,
        zgId: nextZgId,
        gender: genderNormalized,
        birthday: nextBirthday,
        school: nextSchool,
        skills
      };
    } catch (error) {
      console.error(error);
      // 把后端的具体原因透出来（例如"同行号支持中文、字母、数字、下划线，长度 4-32"），
      // 否则用户只能看到笼统的"保存失败"，无法自查。
      setSaveMessage(error instanceof ApiError ? error.message : "保存失败，请稍后重试");
    } finally {
      setIsSaving(false);
    }
  };

  const avatarInitial = (displayName.trim().charAt(0) || "知").toUpperCase();

  // 进入页面时请求 auth/me，预填表单；带取消标记避免登出后回写旧数据
  useEffect(() => {
    let cancelled = false;
    const run = async () => {
      try {
        if (!tokens?.accessToken) return;
        const current = await authService.fetchCurrentUser(tokens.accessToken);
        if (cancelled) return;
        setNickname(current.nickname ?? "");
        setBio(current.bio ?? "");
        setZgId(current.zhId ?? "");
        setPhone(current.phone ?? "");
        setSchool(current.school ?? "");
        setBirthday((current.birthday ?? "").slice(0, 10));
        setAvatarUrl(current.avatar || null);
        if (current.gender === "MALE") setGenderText("男");
        else if (current.gender === "FEMALE") setGenderText("女");
        else setGenderText("");
        setGenderError("");
        let loadedSkills: string[] = [];
        if (Array.isArray(current.skills)) loadedSkills = current.skills;
        else if (typeof current.tagJson === "string") {
          try {
            const parsed = JSON.parse(current.tagJson);
            if (Array.isArray(parsed)) {
              loadedSkills = parsed.filter((x) => typeof x === "string");
            }
          } catch (e) {
            console.warn("解析 tagJson 失败", e);
          }
        }
        setSkills(loadedSkills);
        // 记录快照：后续保存只提交相对这份快照发生变化的字段
        baselineRef.current = {
          nickname: current.nickname ?? "",
          bio: current.bio ?? "",
          zgId: current.zhId ?? "",
          gender: current.gender === "MALE" || current.gender === "FEMALE" ? current.gender : "",
          birthday: (current.birthday ?? "").slice(0, 10),
          school: current.school ?? "",
          skills: loadedSkills
        };
      } catch (error) {
        console.error("获取当前用户失败", error);
      }
    };
    void run();
    return () => { cancelled = true; };
    // 仅在进入页面时或令牌变化时触发
  }, [tokens?.accessToken]);

  // 退出登录时立刻清空本地个人信息状态，避免残留显示
  useEffect(() => {
    if (!tokens?.accessToken || !user) {
      setNickname("");
      setBio("");
      setZgId("");
      setGenderText("");
      setGenderError("");
      setBirthday("");
      setSchool("");
      setPhone("");
      setSkills([]);
      setAvatarUrl(null);
    }
  }, [tokens?.accessToken, user]);

  return (
    <AppLayout
      variant="cardless"
      header={
        <MainHeader
          headline="编辑个人资料"
          subtitle="完善信息，帮助同学们更快认识你"
          rightSlot={<AuthStatus />}
        />
      }
    >
      <form className={styles.pageCard} onSubmit={onSubmit}>
        <SectionHeader
          title="基本信息"
          subtitle="头像、昵称、联系方式等"
          actions={<>
            <button type="button" className="ghost-button" onClick={() => navigate("/profile")}>返回</button>
            <button type="submit" className="ghost-button" disabled={isSaving}>{isSaving ? "保存中..." : "保存修改"}</button>
          </>}
        />

        <div className={styles.grid}>
          <div className={styles.avatarPanel}>
            <div className={styles.avatarPreview} onClick={onAvatarClick} role="button" aria-label="点击上传头像" tabIndex={0}>
              <Avatar src={avatarUrl} name={displayName} initials={avatarInitial} className={styles.avatarImg} />
            </div>
            {/* 隐藏的文件输入，由点击头像触发 */}
            <input ref={fileInputRef} id="avatar" type="file" accept="image/jpeg,image/png,image/gif" onChange={onAvatarFileChange} style={{ display: "none" }} />
            {uploading ? <span style={{ color: "var(--color-text-muted)" }}>上传中...</span> : null}
          </div>

          <div className={styles.fieldGroup}>
            <div className={styles.field}>
              <label className={styles.label} htmlFor="nickname">昵称</label>
              <input id="nickname" className={styles.input} value={nickname} onChange={e => setNickname(e.target.value)} placeholder="填写你的昵称" />
            </div>
            <div className={styles.field}>
              <label className={styles.label} htmlFor="phone">手机</label>
              {/* 手机号是账号标识，后端 PATCH 不接受修改，这里只读，避免"改了没生效"的误解 */}
              <input id="phone" className={styles.input} value={phone} readOnly title="手机号是登录账号，暂不支持修改" />
            </div>
            <div className={styles.field}>
              <label className={styles.label} htmlFor="zgId">同行 ID</label>
              <input id="zgId" className={styles.input} value={zgId} onChange={e => setZgId(e.target.value)} placeholder="用于个性化主页地址" />
            </div>
            <div className={styles.field}>
              <label className={styles.label} htmlFor="gender">性别</label>
              <input
                id="gender"
                className={styles.input}
                value={genderText}
                onChange={e => {
                  const val = e.target.value.trim();
                  setGenderText(val);
                  if (!val || val === "男" || val === "女") {
                    setGenderError("");
                  } else {
                    setGenderError("性别仅支持“男”或“女”");
                  }
                }}
                placeholder="请输入 男 或 女"
              />
              {genderError ? <span className={styles.errorMessage}>{genderError}</span> : null}
            </div>
            <div className={styles.field}>
              <label className={styles.label} htmlFor="birthday">生日</label>
              <input id="birthday" className={styles.input} type="date" value={birthday} onChange={e => setBirthday(e.target.value)} />
            </div>
            <div className={styles.field}>
              <label className={styles.label} htmlFor="school">学校/机构</label>
              <input id="school" className={styles.input} value={school} onChange={e => setSchool(e.target.value)} placeholder="填写你的所在学校或机构" />
            </div>
            <div className={`${styles.field} ${styles.fullWidth}`}>
              <label className={styles.label} htmlFor="skills">擅长领域</label>
              <TagInput id="skills" value={skills} onChange={setSkills} placeholder="输入标签后按回车" />
            </div>
            <div className={`${styles.field} ${styles.fullWidth}`}>
              <label className={styles.label} htmlFor="bio">个人简介</label>
              <textarea id="bio" className={styles.textarea} value={bio} onChange={e => setBio(e.target.value)} placeholder="介绍一下自己..." />
            </div>
          </div>
        </div>

        <div className={styles.actions}>
          {saveMessage ? <span style={{ color: "var(--color-primary-strong)" }}>{saveMessage}</span> : null}
        </div>
      </form>
    </AppLayout>
  );
};

export default EditProfilePage;