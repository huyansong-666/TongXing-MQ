/** 「加入学习」相关类型 */

/** 加入 / 移出学习的响应 */
export type LearningActionResponse = {
  postId: string;
  /** 操作后是否处于「已加入学习」状态 */
  learning: boolean;
  /** 本次是否真的产生了状态变化（重复加入时为 false，接口幂等） */
  changed: boolean;
};

/** 查询某篇知文是否已加入学习 */
export type LearningStatusResponse = {
  postId: string;
  learning: boolean;
};
