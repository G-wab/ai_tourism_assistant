package org.example.traveljavaserver.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

@Data
@TableName("chat_message")
public class ChatMessage {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String sessionId;
    /** system / user / assistant / tool */
    private String role;
    private String content;
    private String toolName;
    private String toolCallId;
    /** JSON 字符串，保存 assistant 主动调用的工具列表 */
    private String toolCalls;
    private LocalDateTime createdAt;
}