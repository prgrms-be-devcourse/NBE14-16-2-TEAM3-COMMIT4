package com.back.domain.posting.crawl;

import java.util.Optional;
import org.springframework.stereotype.Component;

/** 수집한 공고의 원문을 다시 읽는다. */
@Component
public class PostingBodyReader {

    public Optional<String> read(long postingId, String sourceUrl, String companyName) {
        return Optional.empty();
    }
}
