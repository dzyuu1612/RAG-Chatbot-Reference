package com.blueai.product;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;

/** Versioned customer preferences only. No catalogue prices, supplier payloads, credentials or KB evidence. */
public record ProductConversationState(
        @Min(1) @Max(1) int version,
        @Size(max=249) Set<@Pattern(regexp="[A-Z]{2}") String> countries,
        @Size(max=8) List<@Min(0) @Max(9999) Integer> durations,
        boolean calendarMonth,boolean requiresDuration,boolean durationAmbiguous,boolean invalidDates,
        @Pattern(regexp="\\d{4}-\\d{2}-\\d{2}") String departureDate,
        @Pattern(regexp="\\d{4}-\\d{2}-\\d{2}") String returnDate,
        @Size(max=40) @Pattern(regexp="\\d+(?:\\.\\d+)?") String budgetAmount,
        @Pattern(regexp="VND|USD|EUR|GBP|CNY|JPY|KRW") String budgetCurrency,
        boolean budgetPending,@Valid ProductDataRequirement data,boolean dataPending,
        @Size(max=160) String selectedSku,boolean selectionInvalid,
        @Size(max=6) List<@Size(max=160) String> displayedSkus
) {
    public ProductConversationState {
        countries=countries==null?Set.of():Set.copyOf(countries);
        durations=durations==null?List.of():List.copyOf(durations);
        displayedSkus=displayedSkus==null?List.of():List.copyOf(displayedSkus);
    }
    public ProductConversationState withDisplayedSkus(List<String> skus) {
        return new ProductConversationState(version,countries,durations,calendarMonth,requiresDuration,durationAmbiguous,invalidDates,
                departureDate,returnDate,budgetAmount,budgetCurrency,budgetPending,data,dataPending,selectedSku,selectionInvalid,skus);
    }
}
