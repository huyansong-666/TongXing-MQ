import { FormEvent, useCallback, useEffect, useRef, useState } from "react";
import { Link, useNavigate, useSearchParams } from "react-router-dom";
import { useAuth } from "@/context/AuthContext";
import { apiFetch, ApiError } from "@/services/apiClient";
import AppLayout from "@/components/layout/AppLayout";
import AuthStatus from "@/features/auth/AuthStatus";
import { outingTemplates, type OutingTemplate } from "./outingGuides";
import "./outings.css";

type Outing = {
  id: string; title: string; place: string; details: string; opensAt: number;
  startsAt: number; capacity: number; available: number; host: boolean;
  state: "QUEUED" | "HELD" | "CONFIRMED" | "EXPIRED" | "CANCELLED" | null;
  ticket: string | null; deadline: number;
};
const path = "/api/v1/outings";
const time = (ms: number) => new Date(ms).toLocaleString("zh-CN", {
  month: "long", day: "numeric", hour: "2-digit", minute: "2-digit", hour12: false
});
const message = (e: unknown) => e instanceof ApiError && e.status===429 ? "报名请求较多，请稍后再试" : e instanceof Error ? e.message : "请求失败，请稍后重试";

export default function Outings() {
  const { user } = useAuth();
  const navigate = useNavigate();
  const [query, setQuery] = useSearchParams();
  const [items, setItems] = useState<Outing[] | null>(null);
  const [busy, setBusy] = useState(false);
  const [editing, setEditing] = useState(false);
  const [draft, setDraft] = useState<OutingTemplate | null>(null);
  const formRef = useRef<HTMLFormElement>(null);
  useEffect(() => { if (editing) formRef.current?.scrollIntoView({ block: "nearest" }); }, [editing, draft]);
  useEffect(() => {
    const category = query.get("template");
    if (!user || !category) return;
    const template = outingTemplates.find(item => item.category === category);
    if (template) {
      setDraft(template);
      setEditing(true);
    }
    const remaining = new URLSearchParams(query);
    remaining.delete("template");
    setQuery(remaining, { replace: true });
  }, [query, setQuery, user]);
  const [error, setError] = useState("");
  const [offline, setOffline] = useState("");
  const [mine, setMine] = useState(false);
  const seq = useRef(0);
  const refresh = useCallback(async () => {
    const request = ++seq.current;
    try {
      const rows = await apiFetch<Outing[]>(path + (mine ? "?mine=true" : ""));
      if (request === seq.current) { setItems(rows); setOffline(""); }
    } catch (e) { if (request === seq.current) setOffline(message(e)); }
  }, [mine]);
  useEffect(() => {
    setItems(null);
    void refresh();
    const timer = window.setInterval(() => { if (!document.hidden) void refresh(); }, 4000);
    return () => { ++seq.current; clearInterval(timer); };
  }, [refresh, user]);
  function login(from = "/") {
    if (user) return true;
    navigate("/login", { state: { from } });
    return false;
  }
  async function post(suffix: string, body?: object) {
    if (busy || !login()) return;
    setBusy(true); setError("");
    try {
      await apiFetch(path + suffix, { method: "POST", body });
      if (body) { setEditing(false); setMine(true); }
    } catch (e) { setError(message(e)); }
    finally { if(!body || mine) await refresh(); setBusy(false); }
  }
  function publish(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const form = new FormData(e.currentTarget);
    const date = (key: string) => new Date(String(form.get(key))).getTime();
    void post("", { title: form.get("title"), place: form.get("place"), details: form.get("details"),
      capacity: Number(form.get("capacity")), startsAt: date("start"), opensAt: form.get("open") ? date("open") : 0 });
  }
  const rows = items?.filter(x => !mine || x.host || ["HELD","QUEUED","CONFIRMED"].includes(x.state || ""));
  const now = Date.now();
  return <AppLayout variant="cardless"><main className="outdoor">
    <header className="outing-header"><Link to="/" className="outing-brand">同行 <span>户外活动</span></Link><AuthStatus /></header>
    <section className="trail">
      <svg viewBox="0 0 700 200" preserveAspectRatio="none" aria-hidden="true">
        <circle cx="560" cy="68" r="37" fill="#ffc477"/>
        <path fill="#599582" d="M0 195L260 167L403 77L450 96L516 56L700 154V200H0Z"/>
        <path fill="#347365" d="M0 200L390 145L440 156L589 88L632 101L700 73V200Z"/>
        <path fill="#20564d" d="M0 200L370 173L483 189L700 132V200Z"/>
      </svg>
      <div className="trail-copy">
        <h1>周末，一起去户外。</h1>
        <p>约伴徒步、沿海骑行、清晨看日出。找一场感兴趣的活动，或约上同伴出发。</p>
        <div className="trail-actions">
          <button type="button" onClick={() => { if (editing) setEditing(false); else if (login()) { setDraft(null); setEditing(true); } }}>{editing ? "收起表单" : "发起活动"}</button>
          <Link to="/feed">浏览游记 <span aria-hidden="true">↗</span></Link>
        </div>
      </div>
    </section>
    {editing && <form key={draft?.category ?? "blank"} ref={formRef} onSubmit={publish}>
      <label>活动名称<input required name="title" maxLength={80} placeholder="周六 · 崂山轻徒步" defaultValue={draft?.title}/></label>
      <label>集合地点<input required name="place" maxLength={160} placeholder="填写方便找到的集合点"/></label>
      <label>开放报名（留空立即开放）<input type="datetime-local" name="open"/></label>
      <label>出发时间<input required type="datetime-local" name="start"/></label>
      <label>可报名人数<input type="number" required min="1" max="10000" name="capacity" defaultValue={draft?.capacity ?? 12}/></label>
      <label className="wide">行程和装备<textarea required name="details" maxLength={1200} rows={4} defaultValue={draft?.details}/></label>
      <button disabled={busy}>发布招募</button>
    </form>}
    <div className="outing-section-title"><h2>活动招募</h2><p>报名成功后记得在时限内确认，超时会自动释放名额。</p></div>
    <nav aria-label="活动筛选">{["近期活动","我参与的"].map((t,i)=><button key={t} aria-pressed={mine===!!i}
      onClick={()=>{if(!i || login()) setMine(!!i)}}>{t}</button>)}</nav>
    {(error || offline) && <p role="alert">{error || offline}</p>}
    {!items && !offline && <p>正在加载活动…</p>}
    {!offline && rows?.length === 0 && <div className="outing-empty">
      <strong>{mine ? "你还没有参加近期活动" : "近期还没有公开招募"}</strong>
      <p>{mine ? "可以先到近期活动看看，报名信息会显示在这里。" : "看看下方的活动模板，选一个当作你的下一次出行计划。"}</p>
    </div>}
    <div className="trips">{rows?.map(x=>{
      const joined = x.state==="CONFIRMED";
      const pending = x.state==="QUEUED" || x.state==="HELD";
      const open = now>=x.opensAt && x.available>0 && now<x.startsAt;
      return <article key={x.id}>
        <strong>{time(x.startsAt)} 出发</strong><h2>{x.title}</h2>
        <div>集合地点　{x.place}</div><p>{x.details}</p>
        <progress value={x.capacity-x.available} max={x.capacity}/>
        <small>剩余 {x.available} / {x.capacity} 个名额</small>
        {!pending && !joined && !x.host && <small>报名后请在 15 分钟内确认，最迟至出发前。</small>}
        {pending && <small>{x.deadline<=now ? "已到确认时限，等待释放" : (x.state==="QUEUED"?"正在处理报名，":"名额已预留，")+time(x.deadline)+" 前确认"}</small>}
        {x.state==="EXPIRED" && <small>上次报名超时，名额已释放。</small>}
        <footer>{x.host ? <b>我发起的活动</b> : <>
          {joined ? <b>已确认参加</b> : pending ?
            <button disabled={busy || x.state==="QUEUED" || now>=x.deadline} onClick={()=>post("/"+x.id+"/"+x.ticket+"/confirm")}>确认参加</button> :
            <button disabled={!open || busy} onClick={()=>post("/"+x.id+"/reserve")}>
              {now<x.opensAt ? time(x.opensAt)+" 开放" : x.available ? "立即报名" : "已满员"}</button>}
          {(joined || pending) && <button className="cancel" disabled={busy} onClick={()=>post("/"+x.id+"/"+x.ticket+"/cancel")}>取消报名</button>}
        </>}</footer>
      </article>;
    })}</div>
    <section className="outing-inspiration" aria-labelledby="outing-templates">
      <div className="outing-section-title"><h2 id="outing-templates">活动模板</h2><p>任选一份，填上时间和集合点，就能发起自己的招募。</p></div>
      <div className="outing-guides">
        {outingTemplates.map((template, index) => <article className="outing-guide" key={template.category}>
          <div className={`guide-banner guide-banner-${index}`}><span>{template.category}</span></div>
          <div className="guide-copy"><h3>{template.title}</h3><p>{template.summary}</p>
            <button type="button" onClick={() => { if (login("/?template=" + encodeURIComponent(template.category))) { setDraft(template); setEditing(true); formRef.current?.scrollIntoView({ block: "nearest" }); } }}>用此模板</button>
          </div>
        </article>)}
      </div>
    </section>
    <section className="outing-checklist" aria-labelledby="outing-checklist">
      <h2 id="outing-checklist">出行前确认</h2>
      <ul><li>核对集合点、出发时间和返程交通</li><li>查看天气，按路线准备补给和装备</li><li>无法到场时及时取消报名，释放名额</li></ul>
    </section>
  </main></AppLayout>;
}
