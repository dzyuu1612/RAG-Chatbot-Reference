package com.blueai.product;

import com.blueai.rag.chat.service.ReplyLanguagePolicy;
import java.math.BigDecimal;
import java.util.*;

/** Deterministic VI/EN/ZH prose; source names and numeric facts never pass through a model. */
final class ProductReplyRenderer {
    private ProductReplyRenderer() { }
    private static String tr(String language, String vi, String en, String zh) {
        return switch (language) { case "en" -> en; case "zh" -> zh; default -> vi; };
    }
    static Optional<String> reply(ProductAdvisor.Grounding grounding, ReplyLanguagePolicy.State state) {
        String code = state == null ? "vi" : state.code().toLowerCase(Locale.ROOT);
        String language = code.startsWith("zh") ? "zh" : code.startsWith("en") ? "en" : "vi";
        return switch (grounding.status()) {
            case NONE -> Optional.empty();
            case UNAVAILABLE -> Optional.of(tr(language,
                    "Hiện mình chưa thể xác minh danh mục sản phẩm và giá hiện tại. Điều này không có nghĩa là không có gói cước. Vui lòng thử lại sau.",
                    "I cannot currently verify the product catalogue or current prices. This does not mean there are no plans. Please try again later.",
                    "目前无法核实产品目录及当前价格。这并不代表没有套餐，请稍后重试。"));
            case STALE -> Optional.of(tr(language,
                    "Bản danh mục hiện có đã quá hạn cập nhật nên mình chưa thể xác nhận gói và giá hiện tại. Vui lòng thử lại sau khi danh mục được cập nhật.",
                    "The cached catalogue is out of date, so I cannot confirm current plans or prices. Please try again after it is refreshed.",
                    "缓存目录已过期，暂时无法确认当前套餐或价格。请在目录更新后重试。"));
            case NEEDS_DETAILS -> Optional.of(details(language,grounding));
            case NO_MATCHES -> Optional.of(tr(language,
                    "Mình chưa xác minh được gói đáp ứng đầy đủ yêu cầu trong bản danh mục hiện tại. Bạn có muốn điều chỉnh quốc gia, số ngày, dung lượng hoặc ngân sách không?",
                    "I could not verify a plan meeting all your constraints in the current catalogue. Would you like to adjust the destinations, number of days, data allowance or budget?",
                    "当前目录中暂未核实到满足全部条件的套餐。是否需要调整目的地、旅行天数、流量或预算？"));
            case MATCHES -> Optional.of(matches(language, grounding.facts()) + (grounding.details().contains(ProductAdvisor.Detail.SUPPORT_FOLLOWUP)
                    ? "\n" + ProductLabels.label(language,"supportNext") : ""));
        };
    }
    private static String details(String language,ProductAdvisor.Grounding grounding) {
        Set<ProductAdvisor.Detail> details=grounding.details();
        List<String> prompts = new ArrayList<>();
        var trip=grounding.request();
        if(details.contains(ProductAdvisor.Detail.SELECTION))return tr(language,
                "Mình chưa xác định được gói tương ứng trong danh sách vừa gửi. Vui lòng gửi mã gói (SKU), hoặc yêu cầu xem lại danh sách để chọn chính xác.",
                "I could not identify that option in the last displayed list. Please send its SKU, or ask to see the list again so I can check the correct plan.",
                "暂时无法确定您在上一份列表中选择的套餐。请发送套餐SKU，或要求重新显示列表，以便准确核实。");
        if(trip.dates()!=null) {
            var dates=trip.dates();
            String start=dates.start().toString(),end=dates.end().toString();
            prompts.add(tr(language,
                    "Từ "+start+" đến "+end+" cách nhau "+dates.elapsedDays()+" ngày; nếu cần dùng cả ngày đầu và ngày cuối thì có "+dates.inclusiveDays()+" ngày lịch. Vui lòng xác nhận số ngày thực tế cần dùng dữ liệu.",
                    "From "+start+" to "+end+" the dates are "+dates.elapsedDays()+" days apart; using data on both the first and last dates spans "+dates.inclusiveDays()+" calendar days. Please confirm the actual number of data-use days.",
                    "从"+start+"到"+end+"相差"+dates.elapsedDays()+"天；如果首尾两天都需要使用数据，则涉及"+dates.inclusiveDays()+"个日历日。请确认实际需要使用数据的天数。"));
        }
        if(details.contains(ProductAdvisor.Detail.SHORTER_VALIDITY)) {
            int maximum=grounding.facts().stream().map(ProductFacts::validityDays).filter(Objects::nonNull).max(Integer::compareTo).orElseThrow();
            String countries=trip.countries().stream().map(code->ProductLabels.country(code,language)).sorted().collect(java.util.stream.Collectors.joining(", "));
            prompts.add(tr(language,
                    "Hiện có gói phủ sóng "+countries+", nhưng thời hạn cao nhất trong các gói đã xác minh theo các điều kiện còn lại là "+maximum+" ngày. Mình chưa xác minh được một gói đủ ít nhất "+trip.days()+" ngày. Gói "+maximum+" ngày không đủ cho toàn bộ nhu cầu này. Bạn muốn xem gói "+maximum+" ngày hay nhờ CSKH kiểm tra phương án khác? Mình không tự khẳng định có thể gia hạn, nạp thêm hoặc ghép gói.",
                    "There are plans covering "+countries+", but the longest verified option under your other constraints lasts "+maximum+" days. I have not verified a single plan lasting at least "+trip.days()+" days. A "+maximum+"-day plan does not cover this whole requirement. Would you like to view "+maximum+"-day options or ask support to check alternatives? Extension, top-up and combining plans are not confirmed.",
                    "目前有覆盖"+countries+"的套餐，但在符合其他条件的已核实套餐中，最长有效期为"+maximum+"天。暂未核实到单个有效期至少"+trip.days()+"天的套餐。"+maximum+"天套餐不能覆盖本次全部需求。您想查看"+maximum+"天套餐，还是请人工客服核实其他方案？目前不能确认可以延期、充值或组合套餐。"));
            return String.join("\n",prompts);
        }
        if(details.contains(ProductAdvisor.Detail.DATE_RANGE) && !grounding.facts().isEmpty()) {
            prompts.add(tr(language,"Các gói dưới đây đáp ứng tối thiểu "+trip.days()+" ngày giữa hai ngày đã nêu; vẫn cần xác nhận nhu cầu sử dụng cả ngày đầu và ngày cuối:",
                    "These options meet the minimum "+trip.days()+" days between the dates; coverage of both calendar endpoints still needs confirmation:",
                    "以下套餐按两日期间至少"+trip.days()+"天筛选；能否包含首尾两个日期仍需确认："));
            prompts.add(matches(language,grounding.facts()));
            return String.join("\n",prompts);
        }
        if(details.contains(ProductAdvisor.Detail.INVALID_DATES)) prompts.add(tr(language,
                "Ngày đi/ngày về chưa hợp lệ hoặc định dạng chưa rõ. Vui lòng ghi hai ngày đầy đủ theo YYYY-MM-DD, hoặc cho biết số ngày cần dùng dữ liệu.",
                "The dates are invalid or ambiguous. Please supply two complete YYYY-MM-DD dates or the number of data-use days.",
                "日期无效或格式不明确。请提供两个完整的YYYY-MM-DD日期，或直接告知需要使用数据的天数。"));
        if(details.contains(ProductAdvisor.Detail.RETURN_DATE))prompts.add(tr(language,
                "Mình đã ghi nhận ngày đi. Bạn về ngày nào? Vui lòng ghi đầy đủ YYYY-MM-DD.",
                "I have your departure date. What is your return date? Please use YYYY-MM-DD.",
                "已记录出发日期。请提供返回日期，格式为YYYY-MM-DD。"));
        if(details.contains(ProductAdvisor.Detail.DEPARTURE_DATE))prompts.add(tr(language,
                "Mình đã ghi nhận ngày về. Bạn khởi hành ngày nào? Vui lòng ghi đầy đủ YYYY-MM-DD.",
                "I have your return date. What is your departure date? Please use YYYY-MM-DD.",
                "已记录返回日期。请提供出发日期，格式为YYYY-MM-DD。"));
        if(details.contains(ProductAdvisor.Detail.DATA_REQUIREMENT))prompts.add(tr(language,
                "Vui lòng xác nhận dung lượng tối thiểu và đó là tổng dung lượng hay dung lượng mỗi ngày, ví dụ 10 GB tổng cộng hoặc 1 GB/ngày.",
                "Please confirm the minimum data allowance and whether it is total or per day, for example 10 GB total or 1 GB/day.",
                "请确认最低流量要求以及是总流量还是每日流量，例如总共10 GB或每天1 GB。"));
        if (details.contains(ProductAdvisor.Detail.COUNTRY)) prompts.add(tr(language,
                "Bạn sẽ đến quốc gia nào?", "Which countries will you visit?", "您将前往哪些国家或地区？"));
        if (details.contains(ProductAdvisor.Detail.CALENDAR_MONTH)) prompts.add(tr(language,
                "Một tháng có thể là 30 hoặc 31 ngày; vui lòng cho biết ngày đi, ngày về hoặc số ngày chính xác để kiểm tra thời hạn gói.",
                "A month may mean 30 or 31 days; please provide your travel dates or exact number of days so I can check plan validity.",
                "一个月可能是30天或31天；请提供出发和返回日期，或准确的旅行天数，以便核实套餐有效期。"));
        else if (details.contains(ProductAdvisor.Detail.DAYS) || details.contains(ProductAdvisor.Detail.MULTIPLE_DURATIONS))
            prompts.add(tr(language, "Vui lòng cho biết số ngày chính xác hoặc ngày đi và ngày về.",
                    "Please provide the exact number of days or your travel dates.", "请提供准确的旅行天数，或出发和返回日期。"));
        if (details.contains(ProductAdvisor.Detail.BUDGET_CURRENCY)) prompts.add(tr(language,
                "Vui lòng ghi rõ số tiền và mã tiền tệ của ngân sách, ví dụ VND hoặc USD; mình không tự quy đổi tiền tệ.",
                "Please specify the budget amount and currency code, such as VND or USD; I do not assume an exchange rate.",
                "请注明预算金额及货币代码，例如VND或USD；我不会自行换算货币。"));
        return String.join(" ", prompts);
    }
    private static String matches(String language, List<ProductFacts> facts) {
        StringBuilder text = new StringBuilder(tr(language,
                "Các gói trong bản danh mục đã đồng bộ (tối đa 6 gói):",
                "Plans in the synchronized catalogue (up to 6):", "已同步目录中的套餐（最多6个）："));
        for (ProductFacts fact : facts) {
            text.append("\n- ").append(fact.sku()).append(" — ").append(ProductLabels.name(fact,language));
            text.append("; ").append(tr(language, "phủ sóng: ", "coverage: ", "覆盖："));
            text.append(fact.countryCodes().isEmpty() ? tr(language, "chưa xác định", "not verified", "尚未核实") : fact.countryCodes().stream().map(country -> ProductLabels.country(country,language)).collect(java.util.stream.Collectors.joining(", ")));
            text.append("; ").append(tr(language, "thời hạn: ", "validity: ", "有效期："));
            text.append(fact.validityDays() == null ? tr(language, "chưa xác định", "not verified", "尚未核实")
                    : fact.validityDays() + tr(language, " ngày", " days", "天"));
            text.append("; ").append(tr(language, "dữ liệu: ", "data: ", "流量："));
            ProductFacts.DataAllowance data = fact.data();
            if (data == null) text.append(tr(language, "chưa xác minh dung lượng và đơn vị", "amount and unit not verified", "流量及单位尚未核实"));
            else {
                if (data.unlimited()) text.append(tr(language,"không giới hạn","unlimited","不限量"));
                else text.append(number(data.amount())).append(' ').append(data.unit());
                text.append(switch (data.period()) {
                    case TOTAL -> tr(language, " tổng cộng", " total", "（总流量）");
                    case DAILY -> tr(language, "/ngày", "/day", "/天");
                    case UNKNOWN -> tr(language, " (chưa xác định tổng hay mỗi ngày)", " (total/daily basis not verified)", "（总量或每日用量尚未核实）");
                });
            }
            text.append("; ").append(tr(language, "giá bán lẻ đề xuất: ", "suggested retail price: ", "建议零售价："));
            if (fact.sellingPrice() == null)
                text.append(tr(language, "chưa xác minh giá và tiền tệ", "amount and currency not verified", "金额及货币尚未核实"));
            else if (fact.currencyCode() == null)
                text.append(number(fact.sellingPrice())).append(tr(language," (chưa xác minh tiền tệ)"," (currency not verified)","（货币尚未核实）"));
            else text.append(ProductLabels.price(fact.sellingPrice(),fact.currencyCode(),language));
            if (fact.conditions() != null) {
                if (!fact.conditions().supportedNetworks().isEmpty())
                    text.append("; ").append(tr(language,"công nghệ mạng hỗ trợ: ","supported network technology: ","支持网络制式："))
                            .append(String.join("/",fact.conditions().supportedNetworks()));
                if (Boolean.FALSE.equals(fact.conditions().topUpSupported()))
                    text.append("; ").append(tr(language,"không hỗ trợ nạp thêm","top-up not supported","不支持充值"));
            }
        }
        boolean sandbox = facts.stream().anyMatch(fact -> "SANDBOX".equals(fact.provenance().environment()));
        if (sandbox) text.append('\n').append(tr(language,
                "Đây là dữ liệu SANDBOX, không phải báo giá production đã xác minh.",
                "This is SANDBOX data, not a verified production quote.", "以上为SANDBOX测试数据，并非已核实的正式报价。"));
        text.append('\n').append(tr(language,
                "Thông tin phản ánh lần đồng bộ gần nhất, không phải kiểm tra trực tiếp tại thời điểm trò chuyện.",
                "Information reflects the last synchronization, rather than a live check during this chat.",
                "信息来自最近一次同步，并非本次对话时实时查询。"));
        return text.toString();
    }
    private static String number(BigDecimal value) { return value.stripTrailingZeros().toPlainString(); }
}
