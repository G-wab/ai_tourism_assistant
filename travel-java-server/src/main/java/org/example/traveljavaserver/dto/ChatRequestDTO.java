package org.example.traveljavaserver.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

@Data
public class ChatRequestDTO {
    @NotBlank(message = "消息不能为空")
    private String message;

    /** 会话 ID，由前端生成并保存到 localStorage；首次为空时由后端创建 */
    private String sessionId;
}