package com.blueai.product;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.*;
import java.util.*;
import java.util.regex.Pattern;

/** Customer constraints only; never contains cached prices or a model-generated product. */
public record ProductSalesRequirements(Boolean topUpRequired,
        @Size(max=2) Set<@jakarta.validation.constraints.Pattern(regexp="4G|5G") String> networks,
        @Min(1) @Max(100) Integer quantity,boolean groupBudget,
        @Size(max=8) Set<Clarification> pending,
        @Size(max=8) List<@Valid TravelLeg> legs) {
    public enum Clarification { DESTINATION, ITINERARY, ALTERNATIVES, CAPABILITIES, BUDGET_SCOPE, QUANTITY }
    public record TravelLeg(@Size(max=249) Set<@jakarta.validation.constraints.Pattern(regexp="[A-Z]{2}") String> countries,@Min(1) @Max(3650) int days) {
        public TravelLeg { countries=Set.copyOf(countries); }
    }
    public ProductSalesRequirements {
        networks=networks==null?Set.of():Set.copyOf(networks);
        pending=pending==null?Set.of():Set.copyOf(pending);
        legs=legs==null?List.of():List.copyOf(legs);
        if(quantity!=null&&(quantity<1||quantity>100)||networks.stream().anyMatch(n->!Set.of("4G","5G").contains(n)))
            throw new IllegalArgumentException("Invalid customer requirements");
    }
    static ProductSalesRequirements empty(){return new ProductSalesRequirements(null,Set.of(),null,false,Set.of(),List.of());}
    ProductSalesRequirements pending(Clarification value,boolean enabled) {
        Set<Clarification> values=new HashSet<>(pending);if(enabled)values.add(value);else values.remove(value);
        return new ProductSalesRequirements(topUpRequired,networks,quantity,groupBudget,values,legs);
    }
    ProductSalesRequirements withLegs(List<TravelLeg> values) {
        return new ProductSalesRequirements(topUpRequired,networks,quantity,groupBudget,pending,values).pending(Clarification.ITINERARY,true);
    }
    public boolean filtersCatalogue(){return Boolean.TRUE.equals(topUpRequired)||!networks.isEmpty();}
    ProductSalesRequirements withoutTopUp(){return new ProductSalesRequirements(null,networks,quantity,groupBudget,pending,legs);}
    public boolean matches(ProductFacts fact) {
        var conditions=fact.conditions();
        return !filtersCatalogue() || conditions!=null
                &&(!Boolean.TRUE.equals(topUpRequired)||Boolean.TRUE.equals(conditions.topUpSupported()))
                &&conditions.supportedNetworks().containsAll(networks);
    }
    ProductCatalogService.Budget perUnit(ProductCatalogService.Budget budget) {
        if(budget==null||!groupBudget||quantity==null)return budget;
        return new ProductCatalogService.Budget(budget.amount().divide(BigDecimal.valueOf(quantity),12,RoundingMode.DOWN),budget.currencyCode());
    }
    static ProductSalesRequirements update(ProductSalesRequirements previous,String input,boolean hasBudget) {
        ProductSalesRequirements old=previous==null?empty():previous;
        String text=ProductQuantities.normalize(input);
        Boolean topup=old.topUpRequired;Set<String> networks=new HashSet<>(old.networks);
        Set<Clarification> pending=new HashSet<>(old.pending);Integer quantity=old.quantity;boolean group=old.groupBudget;
        boolean remove=Pattern.compile("bo (?:cac )?(?:dieu kien|yeu cau)|khong can.*(?:nap them|5g|4g|hotspot|sms)|remove.*(?:condition|requirement)|no.*(?:top.?up|hotspot).*requirement|取消.*(?:条件|要求)|조건.*(?:없|제거|취소|제외)|条件(?:を|は)?(?:解除|取り消し|なし|不要|外)").matcher(text).find();
        if(remove){topup=null;networks.clear();pending.remove(Clarification.CAPABILITIES);}
        else {
            if(Pattern.compile("nap them|top[ -]?up|recharge|充值|续费|續費|추가\\s*충전|충전.*가능|追加チャージ|チャージ可能|リチャージ").matcher(text).find()
                    &&!Pattern.compile("(?:追加)?チャージ(?:は|が|も)?(?:不要|いらない|必要ない)").matcher(text).find())topup=true;
            for(String technology:List.of("4g","5g"))if(Pattern.compile("(?<![a-z0-9])"+technology+"(?![a-z0-9])").matcher(text).find()){
                if(Pattern.compile(technology+"(?:は|が|も)?(?:不要|いらない|必要ない)").matcher(text).find())networks.remove(technology.toUpperCase(Locale.ROOT));
                else networks.add(technology.toUpperCase(Locale.ROOT));
            }
            if(Pattern.compile("hotspot|chia se (?:mang|du lieu)|phat wifi|tether|sms|nghe goi|goi thoai|phone number|voice call|throttl|fup|giam toc|(?:may|iphone).*\\block|\\blocked\\b|tuong thich|compatible|热点|熱點|短信|通话|通話|限速|锁机|鎖機|핫스팟|테더링|문자|음성|전화번호|속도\\s*제한|잠금|テザリング|ホットスポット|通話|電話番号|速度制限|simロック|端末対応").matcher(text).find())pending.add(Clarification.CAPABILITIES);
        }
        var people=Pattern.compile("(?<![a-z0-9])([0-9]+)\\s*(?:nguoi|people|persons?|esims?\\b|sims?\\b|张|張|人|명|개|名|枚)(?!あたり|当たり|につき)").matcher(text);
        if(people.find()) {
            int count=people.group(1).length()>3?101:Integer.parseInt(people.group(1));
            if(count<1||count>100){quantity=null;pending.add(Clarification.QUANTITY);}
            else{quantity=count;pending.remove(Clarification.QUANTITY);}
        }
        boolean perPerson=Pattern.compile("moi (?:nguoi|e?sim)|per (?:person|e?sim)|each (?:person|e?sim)|每人|每张|每張|1인당|일인당|(?:1|一)(?:人|枚)(?:あたり|当たり|につき)").matcher(text).find();
        if(perPerson){group=false;pending.remove(Clarification.BUDGET_SCOPE);}
        else if(Pattern.compile("ca nhom|tong ngan sach|tong cong.*vnd|(?:total|group).{0,20}budget|budget.{0,20}(?:total|group)|总预算|總預算|전체.{0,10}예산|총\\s*예산|(?:グループ|全員|全体|合計).{0,12}予算|予算.{0,12}(?:グループ|全員|全体|合計)|(?:人|名|枚).{0,8}合計").matcher(text).find()){group=true;pending.remove(Clarification.BUDGET_SCOPE);}
        else if(quantity!=null&&quantity>1&&hasBudget&&people.reset().find())pending.add(Clarification.BUDGET_SCOPE);
        if(group&&quantity==null)pending.add(Clarification.QUANTITY);
        return new ProductSalesRequirements(topup,networks,quantity,group,pending,old.legs);
    }
}
