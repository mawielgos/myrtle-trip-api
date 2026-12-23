package com.myrtletrip.participant;

import java.time.LocalDate;
import java.util.List;

/** Historical standings captured at publication for the private daily email composer. */
public record DatedStandings(LocalDate date, List<PublishedContent.Standing> standings) {}
