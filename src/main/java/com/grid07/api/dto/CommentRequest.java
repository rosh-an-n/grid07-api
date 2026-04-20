package com.grid07.api.dto;

import lombok.Data;

@Data
public class CommentRequest {
    private Long authorId;
    private String authorType;
    private String content;
    private Long parentCommentId;
}
