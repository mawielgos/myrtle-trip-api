package com.myrtletrip.scorehistory.dto;

import java.util.List;

/** All rows in one GHIN revision snapshot, newest first. */
public record ReplaceGhinScoreHistoryRequest(
        List<Long> expectedEntryIds,
        List<SaveManualScoreHistoryEntryRequest> entries
) {}
