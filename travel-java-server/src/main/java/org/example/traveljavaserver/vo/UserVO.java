package org.example.traveljavaserver.vo;

import lombok.AllArgsConstructor;
import lombok.Data;
import org.example.traveljavaserver.entity.User;

import java.time.LocalDateTime;

@Data
@AllArgsConstructor
public class UserVO {
    private Long id;
    private String username;
    private String nickname;
    private String role;
    private LocalDateTime createdAt;

    public static UserVO from(User user) {
        return new UserVO(user.getId(), user.getUsername(), user.getNickname(), user.getRole(), user.getCreatedAt());
    }
}
