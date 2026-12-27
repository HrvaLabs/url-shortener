package cc.hrva.urlshortener.service.moderation;

public record LinkBlockedByAdmin(long urlId, String longUrl) {
}
