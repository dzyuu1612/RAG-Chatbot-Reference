package com.blueai.product.pipeline.tier1;

import com.blueai.product.catalog.ProductCatalogService;
import com.blueai.product.model.ProductSalesFlow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ProductCueFilterTest {

    private static final String VIETNAMESE_TRAVEL_BUDGET_PROMPT =
            "chào bạn , dạo này mình áp lực công việc quá , tính tìm nơi nào đó để du lịch khuây khỏa , "
                    + "bạn có thể gợi ý cho mình nước nào đó không ? ngân sách của mình cỡ 20 triệu";

    @ParameterizedTest
    @ValueSource(strings = {
            "tư vấn gói đi Nhật",
            "gợi ý cho mình gói 7 ngày",
            "goi nhat ban 7 ngay",
            "goi y cho minh goi di nhat",
            "Japan eSIM plan",
            "what plans do you have for Japan?",
            "forfaits Japon",
            "paquetes Japon",
            "pacotes Japao",
            "Tarif Japan",
            "san pham esim"
    })
    void hasProductCueAcceptsGenuineProductTerms(String input) {
        String norm = ProductCatalogService.normalize(input);
        assertThat(ProductCueFilter.hasProductCue(input, norm)).as(input).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "gợi ý cho mình nước nào đó",
            "gọi điện cho bạn",
            "gội đầu thư giãn",
            "gối ôm du lịch",
            "goi y cho minh nuoc nao do",
            "goi mo van de",
            "goi dien thoai",
            "goi thoai quoc te",
            "goi mon an ngon",
            "goi do an toi",
            "goi nuoc uong",
            "goi xe ra san bay",
            "goi taxi",
            "goi grab",
            "goi cap cuu",
            "goi canh sat",
            "goi cuu hoa",
            "goi so khan cap",
            "noi nay goi la gi",
            "goi ten thanh pho",
            "goi dau o dau",
            "goi om ngu ngon",
            "my travel plan for Switzerland",
            "trip plans in Europe",
            "vacation plan for summer",
            "holiday plans",
            "tour plan",
            "itinerary plan",
            "weekend plan",
            "sightseeing plan",
            "day plan in Tokyo",
            "daily plan",
            "planning a trip to Japan",
            "plan my vacation",
            "plan our itinerary"
    })
    void hasProductCueRejectsHomophonesAndTravelPlans(String input) {
        String norm = ProductCatalogService.normalize(input);
        assertThat(ProductCueFilter.hasProductCue(input, norm)).as(input).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "giá bao nhiêu",
            "gia re",
            "gói giá tốt",
            "cheapest option",
            "muon mua",
            "ngan sach 200k"
    })
    void hasSalesCueAcceptsGenuineSalesSignals(String input) {
        String norm = ProductCatalogService.normalize(input);
        assertThat(ProductCueFilter.hasSalesCue(input, norm)).as(input).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "quốc gia nào đẹp",
            "gia đình mình đi chơi",
            "tham gia tour",
            "chuyên gia du lịch",
            "tác giả nổi tiếng",
            "khán giả",
            "độc giả",
            "diễn giả",
            "hành giả",
            "gia sư",
            "giá trị văn hóa",
            "hàng giả",
            "đồng hồ giả",
            "đồ giả",
            "người già",
            "giã từ",
            "giạ lúa",
            "travel plans"
    })
    void hasSalesCueRejectsVietnameseGiaHomophonesAndPhrases(String input) {
        String norm = ProductCatalogService.normalize(input);
        assertThat(ProductCueFilter.hasSalesCue(input, norm)).as(input).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "eSIM Nhật",
            "e-sim",
            "SIM du lịch",
            "10GB data",
            "500MB",
            "1TB",
            "internet tốc độ cao",
            "roaming fee",
            "connectivity",
            "wifi hotspot",
            "4G 5G LTE",
            "unlimited",
            "SKU BLU-ESIM-JP-7D-1234abcd",
            "dung lượng cao",
            "kết nối ổn định",
            "sản phẩm mới",
            "gói đi Nhật",
            "có mạng ở Nhật không",
            "o Nhat mang co manh khong",
            "cước phí",
            "cuoc phi roaming",
            "流量",
            "데이터 로밍",
            "データ 通信",
            "интернет роуминг",
            "แพ็กเกจ ซิม เน็ต",
            "सिम प्लान डेटा",
            "ຊິມ ແພັກເກດ",
            "ស៊ីម កញ្ចប់",
            "شريحة باقة بيانات"
    })
    void hasExplicitConnectivityCueAcceptsConnectivityTokens(String input) {
        assertThat(ProductCueFilter.hasExplicitConnectivityCue(input)).as(input).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "ngân sách",
            "budget",
            "price",
            "buy",
            "mua",
            "gợi ý",
            "quốc gia",
            "gia đình",
            "ở đó có được mang theo thuốc lá không?",
            "o do co duoc mang theo thuoc la khong?",
            "mang sang Thuy Si",
            "mang vao khach san",
            "mang di du lich",
            "mang qua tang",
            "mang thuoc",
            "mang vape",
            "mang thit",
            "mang tien mat",
            "mang hanh ly",
            "mang pin du phong",
            "mắng mỏ",
            "mảng tường",
            "cuộc sống ở đó",
            "cuoc song o Thuy Si",
            "cuoc goi khac",
            "cuoc tro chuyen",
            "cuoc hen",
            "ca cuoc",
            "travel plans",
            "covid-19",
            "iphone-15"
    })
    void hasExplicitConnectivityCueRejectsNonConnectivityQueries(String input) {
        assertThat(ProductCueFilter.hasExplicitConnectivityCue(input)).as(input).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "tư vấn gói eSIM đi Thụy Sĩ",
            "日本 套餐 流量 多少钱",
            "유심 요금제 가격",
            "データ プラン 料金",
            "купить симку тариф интернет",
            "แพ็กเกจ ซิม เน็ต",
            "सिम प्लान डेटा",
            "ຊິມ ແພັກເກດ",
            "ស៊ីម កញ្ចប់",
            "شريحة باقة بيانات",
            "re nhat",
            "dat nhat",
            "cheapest"
    })
    void hasCatalogOrConnectivityCueMatchesValidCatalogQueries(String input) {
        assertThat(ProductCueFilter.hasCatalogOrConnectivityCue(input)).as(input).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Tell me about Switzerland, is smoking allowed?",
            "tư vấn cho mình về Nước Thụy Sĩ đi , ở đó có được hút thuốc không ?",
            VIETNAMESE_TRAVEL_BUDGET_PROMPT,
            "ngân sách 20 triệu",
            "budget 500 usd",
            "mang theo thuoc",
            "quoc gia nao dep",
            "gia dinh di choi",
            "gợi ý nước nào đó"
    })
    void hasCatalogOrConnectivityCueRejectsTravelAndPolicyQueries(String input) {
        assertThat(ProductCueFilter.hasCatalogOrConnectivityCue(input)).as(input).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            VIETNAMESE_TRAVEL_BUDGET_PROMPT,
            "lịch trình đi Nhật 5 ngày",
            "kế hoạch du lịch tự túc",
            "muốn đi chơi xả stress và nghỉ dưỡng",
            "nên đi đâu ăn gì chơi gì ở đâu",
            "khách sạn resort homestay và vé máy bay",
            "chi phí du lịch và ngân sách du lịch",
            "mùa nào đẹp mấy ngày hợp lý",
            "suggest a destination itinerary",
            "recommend a country for a relaxing trip getaway",
            "trip plan and travel budget",
            "things to do and places to visit sightseeing",
            "where to go stay visit eat travel guide",
            "여행 일정 추천 여행지 추천 여행 코스",
            "旅行プラン 旅程 スケジュール",
            "行程 攻略 旅游推荐",
            "itinéraire à Paris",
            "Reiseplan Schweiz",
            "itinerario por Japón"
    })
    void hasTripPlanningCueDetectsMultilingualTripPlanningSignals(String input) {
        assertThat(ProductCueFilter.hasTripPlanningCue(input)).as(input).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Tư vấn eSIM Nhật Bản 7 ngày",
            "Japan eSIM 10GB",
            "forfait eSIM Europe"
    })
    void hasTripPlanningCueDoesNotTriggerOnPureEsimQueries(String input) {
        assertThat(ProductCueFilter.hasTripPlanningCue(input)).as(input).isFalse();
    }

    @Test
    void queryParserRejectsVietnameseTravelBudgetPromptAndAcceptsEsimQueries() {
        ProductQueryParser parser = new ProductQueryParser();
        assertThat(parser.parse(VIETNAMESE_TRAVEL_BUDGET_PROMPT, List.of(), null).intent()).isFalse();
        assertThat(parser.parse("planning a trip to Switzerland with travel plans", List.of(), null).intent()).isFalse();
        assertThat(parser.parse("tư vấn cho mình về Nước Thụy Sĩ đi , ở đó có được hút thuốc không ?", List.of(), null).intent())
                .isFalse();
        assertThat(parser.parse("Tư vấn gói eSIM đi Nhật 7 ngày giá rẻ", List.of(), null).intent()).isTrue();
    }

    @Test
    void productSalesFlowAvailabilityIgnoresColloquialGoiPhrases() {
        assertThat(ProductSalesFlow.availability(ProductCatalogService.normalize("gợi ý cho mình có không?"))).isFalse();
        assertThat(ProductSalesFlow.availability(ProductCatalogService.normalize("gọi điện có được không?"))).isFalse();
        assertThat(ProductSalesFlow.availability(ProductCatalogService.normalize("gọi món ăn có không?"))).isFalse();
        assertThat(ProductSalesFlow.availability(ProductCatalogService.normalize("gọi xe có không?"))).isFalse();
        assertThat(ProductSalesFlow.availability("gọi điện có không?")).isFalse();
        assertThat(ProductSalesFlow.availability(ProductCatalogService.normalize("gói eSIM Mỹ còn không"))).isTrue();
        assertThat(ProductSalesFlow.availability(ProductCatalogService.normalize("goi nhat con khong?"))).isTrue();
    }
}
