package com.blueai.product.pipeline;

import com.blueai.product.model.ProductConversationState;
import com.blueai.product.pipeline.tier1.ProductAdvisor;
import com.blueai.product.pipeline.tier3.ProductCatalogToolAgent;
import com.blueai.rag.chat.service.LlmChatMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Single orchestrator documenting the 3-tier Hybrid Product Consultation pipeline:
 * <ul>
 *   <li><b>Tier 1 (Deterministic, 0ms):</b> {@link ProductAdvisor} parses SKU, destination, days, dates, and budget via Java rules.</li>
 *   <li><b>Tier 2 (Hybrid JSON Extraction):</b> Triggered by {@link ProductAdvisor} when phrasing is ambiguous and DB lookup needs structured normalization.</li>
 *   <li><b>Tier 3 (LLM Tool-Calling Agent):</b> {@link ProductCatalogToolAgent} chooses SEARCH_CATALOG / INSPECT_DISPLAYED / SELECT_FOR_CHECKOUT / KB_ONLY for open comparisons or complex queries.</li>
 * </ul>
 */
@Service
public class ProductConsultationPipeline {

    private final ProductAdvisor productAdvisor;
    private final ProductCatalogToolAgent toolAgent;

    @Autowired
    public ProductConsultationPipeline(
            @Autowired(required = false) ProductAdvisor productAdvisor,
            @Autowired(required = false) ProductCatalogToolAgent toolAgent
    ) {
        this.productAdvisor = productAdvisor;
        this.toolAgent = toolAgent;
    }

    public ProductAdvisor.Grounding evaluateTier1And2(
            String question,
            List<LlmChatMessage> history,
            boolean publicAccess,
            ProductConversationState state,
            boolean conversationalMode
    ) {
        if (productAdvisor == null) {
            return null;
        }
        return productAdvisor.grounding(question, history, publicAccess, state, conversationalMode);
    }

    public ProductCatalogToolAgent.Resolution evaluateTier3(
            String question,
            List<LlmChatMessage> history,
            boolean publicAccess,
            ProductConversationState originalState
    ) {
        if (toolAgent == null) {
            return ProductCatalogToolAgent.Resolution.passToKb();
        }
        return toolAgent.resolve(question, history, publicAccess, originalState);
    }

    public ProductAdvisor.Grounding recheckCheckoutSelection(ProductConversationState state, boolean publicAccess) {
        if (productAdvisor == null) {
            return null;
        }
        return productAdvisor.recheckCheckoutSelection(state, publicAccess);
    }
}
