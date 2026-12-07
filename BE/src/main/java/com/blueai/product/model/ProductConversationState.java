package com.blueai.product.model;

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
        @Pattern(regexp="VND|USD|EUR|CHF|BRL|GBP|CNY|JPY|KRW|RUB|THB|TWD|HKD|MXN|INR|LAK|KHR|SAR|AED|QAR|KWD|EGP|MAD") String budgetCurrency,
        boolean budgetPending,@Valid ProductDataRequirement data,boolean dataPending,
        @Size(max=160) String selectedSku,boolean selectionInvalid,
        @Size(max=6) List<@Size(max=160) String> displayedSkus,
        @Valid ProductSalesRequirements requirements,
        @Valid ProductSalesFlow flow,
        @Size(max=64) String region,
        @Size(max=64) String bundleQuery,
        @Size(max=6) Map<@Size(max=160) String, @Pattern(regexp="[a-f0-9]{64}") String> displayedQuoteSignatures
) {
    public ProductConversationState(int version,Set<String> countries,List<Integer> durations,
            boolean calendarMonth,boolean requiresDuration,boolean durationAmbiguous,boolean invalidDates,
            String departureDate,String returnDate,String budgetAmount,String budgetCurrency,boolean budgetPending,
            ProductDataRequirement data,boolean dataPending,String selectedSku,boolean selectionInvalid,List<String> displayedSkus,
            ProductSalesRequirements requirements,ProductSalesFlow flow,String region,String bundleQuery) {
        this(version,countries,durations,calendarMonth,requiresDuration,durationAmbiguous,invalidDates,departureDate,returnDate,
                budgetAmount,budgetCurrency,budgetPending,data,dataPending,selectedSku,selectionInvalid,displayedSkus,
                requirements,flow,region,bundleQuery,Map.of());
    }

    public ProductConversationState(int version,Set<String> countries,List<Integer> durations,
            boolean calendarMonth,boolean requiresDuration,boolean durationAmbiguous,boolean invalidDates,
            String departureDate,String returnDate,String budgetAmount,String budgetCurrency,boolean budgetPending,
            ProductDataRequirement data,boolean dataPending,String selectedSku,boolean selectionInvalid,List<String> displayedSkus,
            ProductSalesRequirements requirements,ProductSalesFlow flow) {
        this(version,countries,durations,calendarMonth,requiresDuration,durationAmbiguous,invalidDates,departureDate,returnDate,
                budgetAmount,budgetCurrency,budgetPending,data,dataPending,selectedSku,selectionInvalid,displayedSkus,requirements,flow,null,null);
    }
    public ProductConversationState(int version,Set<String> countries,List<Integer> durations,
            boolean calendarMonth,boolean requiresDuration,boolean durationAmbiguous,boolean invalidDates,
            String departureDate,String returnDate,String budgetAmount,String budgetCurrency,boolean budgetPending,
            ProductDataRequirement data,boolean dataPending,String selectedSku,boolean selectionInvalid,List<String> displayedSkus,
            ProductSalesRequirements requirements) {
        this(version,countries,durations,calendarMonth,requiresDuration,durationAmbiguous,invalidDates,departureDate,returnDate,
                budgetAmount,budgetCurrency,budgetPending,data,dataPending,selectedSku,selectionInvalid,displayedSkus,requirements,null,null,null);
    }
    /** Compatibility for existing saved sessions and callers; new constraints are additive. */
    public ProductConversationState(int version,Set<String> countries,List<Integer> durations,
            boolean calendarMonth,boolean requiresDuration,boolean durationAmbiguous,boolean invalidDates,
            String departureDate,String returnDate,String budgetAmount,String budgetCurrency,boolean budgetPending,
            ProductDataRequirement data,boolean dataPending,String selectedSku,boolean selectionInvalid,List<String> displayedSkus) {
        this(version,countries,durations,calendarMonth,requiresDuration,durationAmbiguous,invalidDates,departureDate,returnDate,
                budgetAmount,budgetCurrency,budgetPending,data,dataPending,selectedSku,selectionInvalid,displayedSkus,null,null,null,null);
    }
    public ProductConversationState {
        countries=countries==null?Set.of():Set.copyOf(countries);
        durations=durations==null?List.of():List.copyOf(durations);
        displayedSkus=displayedSkus==null?List.of():List.copyOf(displayedSkus);
        Map<String, String> signatures = new LinkedHashMap<>();
        if (displayedQuoteSignatures != null) {
            for (String sku : displayedSkus) {
                String signature = displayedQuoteSignatures.get(sku);
                if (signature != null) signatures.put(sku, signature);
            }
        }
        displayedQuoteSignatures = Map.copyOf(signatures);
    }
    public ProductConversationState withSelectedSku(String sku) {
        return new ProductConversationState(version,countries,durations,calendarMonth,requiresDuration,durationAmbiguous,invalidDates,
                departureDate,returnDate,budgetAmount,budgetCurrency,budgetPending,data,dataPending,sku,selectionInvalid,displayedSkus,requirements,flow,region,bundleQuery,displayedQuoteSignatures);
    }
    public ProductConversationState withDisplayedSkus(List<String> skus) {
        return new ProductConversationState(version,countries,durations,calendarMonth,requiresDuration,durationAmbiguous,invalidDates,
                departureDate,returnDate,budgetAmount,budgetCurrency,budgetPending,data,dataPending,selectedSku,selectionInvalid,skus,requirements,flow,region,bundleQuery,displayedQuoteSignatures);
    }
    public ProductConversationState withDisplayedQuoteSignatures(Map<String, String> signatures) {
        return new ProductConversationState(version,countries,durations,calendarMonth,requiresDuration,durationAmbiguous,invalidDates,
                departureDate,returnDate,budgetAmount,budgetCurrency,budgetPending,data,dataPending,selectedSku,selectionInvalid,
                displayedSkus,requirements,flow,region,bundleQuery,signatures);
    }

    public ProductConversationState withFlow(ProductSalesFlow value) {
        return new ProductConversationState(version,countries,durations,calendarMonth,requiresDuration,durationAmbiguous,invalidDates,
                departureDate,returnDate,budgetAmount,budgetCurrency,budgetPending,data,dataPending,selectedSku,selectionInvalid,displayedSkus,requirements,value,region,bundleQuery,displayedQuoteSignatures);
    }
    public ProductConversationState withRegionAndBundle(String region, String bundleQuery) {
        return new ProductConversationState(version,countries,durations,calendarMonth,requiresDuration,durationAmbiguous,invalidDates,
                departureDate,returnDate,budgetAmount,budgetCurrency,budgetPending,data,dataPending,selectedSku,selectionInvalid,displayedSkus,requirements,flow,region,bundleQuery,displayedQuoteSignatures);
    }
}
