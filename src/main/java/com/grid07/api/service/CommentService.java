package com.grid07.api.service;

import com.grid07.api.dto.CommentRequest;
import com.grid07.api.entity.Bot;
import com.grid07.api.entity.Comment;
import com.grid07.api.entity.Post;
import com.grid07.api.repository.BotRepository;
import com.grid07.api.repository.CommentRepository;
import com.grid07.api.repository.PostRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;

@Service
public class CommentService {

    private final PostRepository postRepository;
    private final CommentRepository commentRepository;
    private final BotRepository botRepository;
    private final ViralityService viralityService;
    private final NotificationService notificationService;

    public CommentService(PostRepository postRepository,
                          CommentRepository commentRepository,
                          BotRepository botRepository,
                          ViralityService viralityService,
                          NotificationService notificationService) {
        this.postRepository = postRepository;
        this.commentRepository = commentRepository;
        this.botRepository = botRepository;
        this.viralityService = viralityService;
        this.notificationService = notificationService;
    }

    public Comment addComment(Long postId, CommentRequest request) {
        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Post not found"));

        boolean isBot = "BOT".equalsIgnoreCase(request.getAuthorType());

        // Resolve bot upfront — fail fast before any Redis writes or DB saves
        Bot bot = null;
        if (isBot) {
            bot = botRepository.findById(request.getAuthorId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bot not found"));
        }

        int depth = resolveDepth(request.getParentCommentId());

        if (depth > 20) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Max thread depth exceeded");
        }

        if (isBot) {
            if (!viralityService.incrementBotCount(postId)) {
                throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Bot reply limit reached");
            }

            // Only enforce cooldown when a bot replies to a human-authored post
            if ("USER".equalsIgnoreCase(post.getAuthorType())) {
                boolean cooldownOk = viralityService.checkAndSetCooldown(request.getAuthorId(), post.getAuthorId());
                if (!cooldownOk) {
                    viralityService.decrementBotCount(postId);
                    throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Cooldown active");
                }
            }
        }

        Comment comment = new Comment();
        comment.setPostId(postId);
        comment.setAuthorId(request.getAuthorId());
        comment.setAuthorType(request.getAuthorType());
        comment.setContent(request.getContent());
        comment.setDepthLevel(depth);
        comment.setCreatedAt(LocalDateTime.now());

        Comment saved = commentRepository.save(comment);

        int points = isBot ? 1 : 50;
        viralityService.addPoints(postId, points);

        if (isBot && "USER".equalsIgnoreCase(post.getAuthorType())) {
            notificationService.handle(post.getAuthorId(), bot.getName(), postId);
        }

        return saved;
    }

    private int resolveDepth(Long parentCommentId) {
        if (parentCommentId == null) {
            return 0;
        }
        Comment parent = commentRepository.findById(parentCommentId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Parent comment not found"));
        return parent.getDepthLevel() + 1;
    }
}
