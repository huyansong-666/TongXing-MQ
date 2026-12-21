export const outingTemplates = [
  {
    title: "周末轻徒步",
    category: "轻徒步",
    summary: "选一条短线，按队伍里最慢的速度走。",
    capacity: 8,
    details: "行程：集合点名 → 热身 → 沿步道徒步 → 原路返程。请带饮水、防滑鞋和充电宝；遇恶劣天气取消。请补充集合点、全程里程及预计返回时间。"
  },
  {
    title: "海岸骑行",
    category: "骑行",
    summary: "沿海岸找一段好骑的路，中途留点时间看海。",
    capacity: 6,
    details: "行程：集合检查车辆 → 沿途骑行 → 中途补给 → 返程。请佩戴头盔，提前检查车灯、胎压和刹车。请补充集合点、分段路线和预计返回时间。"
  },
  {
    title: "清晨观日出",
    category: "观景",
    summary: "约好集合时间，一起去视野开阔的地方等天亮。",
    capacity: 6,
    details: "选择开放、视野开阔且安全的观景点。提前核对天气和日出时间，携带保暖层和照明。请补充集合点、交通方式和预计散场时间。"
  },
];

export type OutingTemplate = typeof outingTemplates[number];
