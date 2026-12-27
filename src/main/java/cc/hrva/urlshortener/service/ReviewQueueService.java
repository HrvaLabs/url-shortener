package cc.hrva.urlshortener.service;

import cc.hrva.urlshortener.dto.ReviewEntryResponse;
import cc.hrva.urlshortener.model.LinkReview;
import cc.hrva.urlshortener.model.Url;
import cc.hrva.urlshortener.model.enums.ReportCategory;
import cc.hrva.urlshortener.model.enums.ReviewResolution;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface ReviewQueueService {

    void flag(Url url, List<String> reasons);
    void notice(Url url, List<String> reasons);
    void report(Url url, ReportCategory category, String details);
    void resolveOpen(Url url, ReviewResolution resolution, String resolvedBy);
    int resolveOpenWithOnlyRetiredReasons();
    boolean resolveOpenWithOnlyAFailedAgeLookup(Url url);
    void inspectAgainIfOpen(Url url);
    Page<LinkReview> open(Pageable pageable, String reason);
    Page<ReviewEntryResponse> openEntries(Pageable pageable, String reason, Integer olderThanDays, String search);
    Set<Long> openUrlIds(Collection<Long> urlIds);
    long openCount();
    long openReportCount();

}
