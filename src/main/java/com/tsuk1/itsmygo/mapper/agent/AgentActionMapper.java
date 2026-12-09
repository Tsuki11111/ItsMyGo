package com.tsuk1.itsmygo.mapper.agent;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tsuk1.itsmygo.pojo.entity.agent.AgentAction;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;

public interface AgentActionMapper extends BaseMapper<AgentAction> {

    /**
     * 删除会话时取消该会话里还没确认的草稿，以及还没触发的订单关注（M32）。
     * 已进入执行态的 watch 不在这里取消，由投递逻辑自己校验会话是否存在。
     */
    @Update("UPDATE agent_actions SET status = 'CANCELLED', updated_at = NOW() "
            + "WHERE user_id = #{userId} AND session_id = #{sessionId} "
            + "AND (status = 'PENDING_CONFIRM' "
            + "OR (type = 'ORDER_WATCH' AND status = 'PENDING'))")
    int cancelPendingBySession(@Param("userId") Long userId,
                               @Param("sessionId") String sessionId);

    /** 条件更新：只有 PENDING_CONFIRM 才能被确认/取消，天然防双击 */
    @Update("UPDATE agent_actions SET status = #{to}, updated_at = NOW() "
            + "WHERE action_no = #{actionNo} AND user_id = #{userId} AND status = #{from}")
    int casStatus(@Param("actionNo") String actionNo,
                  @Param("userId") Long userId,
                  @Param("from") String from,
                  @Param("to") String to);

    /** 进入执行态并记录确认时间；与 casStatus 分开，避免取消/过期也写 confirmed_at */
    @Update("UPDATE agent_actions SET status = 'EXECUTING', confirmed_at = NOW(), updated_at = NOW() "
            + "WHERE action_no = #{actionNo} AND user_id = #{userId} AND status = 'PENDING_CONFIRM'")
    int startExecution(@Param("actionNo") String actionNo, @Param("userId") Long userId);

    /**
     * 免确认动作直接进入执行态：不写 confirmed_at（没有用户确认这一步），
     * 其余状态流转与 {@link #startExecution} 一致。
     */
    @Update("UPDATE agent_actions SET status = 'EXECUTING', updated_at = NOW() "
            + "WHERE action_no = #{actionNo} AND user_id = #{userId} AND status = 'PENDING_CONFIRM'")
    int startAutoExecution(@Param("actionNo") String actionNo, @Param("userId") Long userId);

    /** agent 工具执行成功：只有 EXECUTING 能落结果，防重复执行 */
    @Update("UPDATE agent_actions SET status = 'SUCCEEDED', result_json = #{resultJson}, "
            + "error_message = '', executed_at = NOW(), updated_at = NOW() "
            + "WHERE action_no = #{actionNo} AND user_id = #{userId} AND status = 'EXECUTING'")
    int finishExecution(@Param("actionNo") String actionNo,
                        @Param("userId") Long userId,
                        @Param("resultJson") String resultJson);

    /** agent 工具执行失败：只有 EXECUTING 能落失败，避免覆盖已完成动作 */
    @Update("UPDATE agent_actions SET status = 'FAILED', error_message = #{errorMessage}, "
            + "executed_at = NOW(), updated_at = NOW() "
            + "WHERE action_no = #{actionNo} AND user_id = #{userId} AND status = 'EXECUTING'")
    int failExecution(@Param("actionNo") String actionNo,
                      @Param("userId") Long userId,
                      @Param("errorMessage") String errorMessage);
}
