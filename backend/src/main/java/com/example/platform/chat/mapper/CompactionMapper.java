package com.example.platform.chat.mapper;

import com.example.platform.chat.domain.ChatCompaction.Job;
import com.example.platform.chat.domain.ChatCompaction.Receipt;
import com.example.platform.chat.domain.ChatCompaction.Request;
import com.example.platform.chat.domain.ChatCompaction.Status;
import com.example.platform.chat.domain.ChatCompaction.Summary;
import com.example.platform.chat.domain.ChatState.Usage;
import org.apache.ibatis.annotations.Param;

public interface CompactionMapper {
    Summary summary(@Param("session") String session);
    Receipt receipt(Request request);
    Status status(@Param("session") String session, @Param("owner") String owner, @Param("id") String id);
    int expire(@Param("session") String session);
    boolean attempted(Job job);
    int insert(@Param("job") Job job, @Param("skip") String skip, @Param("remainingMillis") long remainingMillis);
    int claim(@Param("id") String id);
    boolean valid(@Param("id") String id, @Param("owner") String owner);
    int finish(@Param("id") String id, @Param("status") String status, @Param("reason") String reason,
               @Param("saved") Integer saved, @Param("usage") Usage usage);
    int createSummary(@Param("job") Job job, @Param("text") String text);
    int advanceSummary(@Param("job") Job job, @Param("text") String text);
}
