package me.rerere.rikkahub.data.db.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import me.rerere.rikkahub.data.db.entity.MemoryConsolidationEntity

// 旧进度是毫秒整数。带消息边界的进度按「扫描时间:末节点 ID:用户时间:已处理的用户消息 ID」
// 存为 SQLite TEXT；整数亲和性会让纯数字继续以 INTEGER 保存。空末节点表示还有积压。
// 更新毫秒未变时也检查末节点，避免漏掉同一毫秒追加的消息，又不让已完成的会话占用扫描名额。
private const val UPDATED = "(m.consolidated_at IS NULL OR c.update_at > CAST(m.consolidated_at AS INTEGER) " +
    "OR (typeof(m.consolidated_at) = 'text' AND (instr(m.consolidated_at, '::') > 0 OR " +
    "instr(m.consolidated_at, ':' || (SELECT n.id FROM message_node AS n WHERE n.conversation_id = c.id " +
    "ORDER BY n.node_index DESC LIMIT 1) || ':') = 0)))"

@Dao
interface MemoryConsolidationDAO {
    @Query("SELECT CAST(consolidated_at AS INTEGER) FROM memory_consolidation WHERE conversation_id = :conversationId")
    suspend fun getConsolidatedAt(conversationId: String): Long?

    @Query("SELECT CAST(consolidated_at AS TEXT) FROM memory_consolidation WHERE conversation_id = :conversationId")
    suspend fun getCursor(conversationId: String): String?

    @Query("INSERT OR REPLACE INTO memory_consolidation(conversation_id, consolidated_at) VALUES (:conversationId, :cursor)")
    suspend fun putCursor(conversationId: String, cursor: String)

    @Upsert
    suspend fun upsert(entity: MemoryConsolidationEntity)

    /** 上次整理之后又有更新的对话，最近更新的在前；是否真有新的轮次要读出消息才知道 */
    @Query(
        "SELECT c.id FROM conversationentity AS c " +
            "LEFT JOIN memory_consolidation AS m ON m.conversation_id = c.id " +
            "WHERE c.assistant_id IN (:assistantIds) " +
            "AND c.update_at >= :since " +
            "AND $UPDATED ORDER BY c.update_at DESC, c.id LIMIT :limit"
    )
    suspend fun getUpdatedConversationIds(assistantIds: List<String>, since: Long, limit: Int): List<String>

    /** [assistantIds] 里有哪些助手存在上次整理之后又有更新的对话 */
    @Query(
        "SELECT DISTINCT c.assistant_id FROM conversationentity AS c " +
            "LEFT JOIN memory_consolidation AS m ON m.conversation_id = c.id " +
            "WHERE c.assistant_id IN (:assistantIds) " +
            "AND c.update_at >= :since " +
            "AND $UPDATED"
    )
    suspend fun getAssistantIdsWithUpdatedConversations(assistantIds: List<String>, since: Long): List<String>
}
