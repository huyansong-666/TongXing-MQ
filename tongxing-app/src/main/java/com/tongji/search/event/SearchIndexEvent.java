package com.tongji.search.event;

/**
 * 搜索索引事件。
 *
 * @param op 操作类型：{@code upsert} 新增/更新，{@code delete} 软删
 * @param id 知文 ID
 */
public record SearchIndexEvent(String op, long id) {

    /** 新增或更新索引文档。 */
    public static SearchIndexEvent upsert(long id) {
        return new SearchIndexEvent("upsert", id);
    }

    /** 从索引中移除文档。 */
    public static SearchIndexEvent delete(long id) {
        return new SearchIndexEvent("delete", id);
    }
}
