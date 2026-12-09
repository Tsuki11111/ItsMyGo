package com.tsuk1.itsmygo.mapper.agent;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tsuk1.itsmygo.pojo.entity.agent.AgentPreference;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

public interface AgentPreferenceMapper extends BaseMapper<AgentPreference> {

    /**
     * 一条 SQL 完成 upsert：并发保存同一用户时不会先查后插产生主键冲突，
     * 也不会像 REPLACE 那样整行删了重插。
     */
    @Insert("""
            INSERT INTO user_agent_preferences
                (user_id, web_search_enabled, stream_enabled)
            VALUES (#{userId}, #{webSearchEnabled}, #{streamEnabled})
            ON DUPLICATE KEY UPDATE
                web_search_enabled = VALUES(web_search_enabled),
                stream_enabled = VALUES(stream_enabled)
            """)
    int upsert(@Param("userId") Long userId,
               @Param("webSearchEnabled") Boolean webSearchEnabled,
               @Param("streamEnabled") Boolean streamEnabled);
}
