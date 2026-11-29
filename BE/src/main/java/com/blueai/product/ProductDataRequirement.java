package com.blueai.product;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

/** Explicit allocation basis prevents daily allowances from masquerading as a total bundle. */
public record ProductDataRequirement(BigDecimal minimumMb,ProductFacts.DataAllowance.Period period,boolean unlimited) {
    public ProductDataRequirement {
        if(period==null||period==ProductFacts.DataAllowance.Period.UNKNOWN||unlimited==(minimumMb!=null)
                ||minimumMb!=null&&(minimumMb.signum()<=0||minimumMb.precision()>30||minimumMb.compareTo(new BigDecimal("1000000000"))>0))
            throw new IllegalArgumentException("Data requirement must have a verified allocation basis and positive bounded amount or unlimited flag");
    }
    private static final Pattern AMOUNT=Pattern.compile("(?i)(?<![a-z0-9.])(\\d+(?:[.,]\\d{1,6})?)\\s*(gb|mb)(?![a-z])");
    private static final Pattern DAILY=Pattern.compile("/\\s*(?:day|ngay|天)|per day|each day|daily|moi ngay|每天|每日");
    private static final Pattern UNLIMITED=Pattern.compile("unlimited (?:data|internet)|(?:data|internet) unlimited|khong gioi han (?:data|du lieu|dung luong)|(?:data|du lieu|dung luong) khong gioi han|无限流量|無限流量|不限流量");
    private static final Pattern REMOVE=Pattern.compile("(?:remove|no|without)\\s+(?:the\\s+)?(?:data minimum|minimum data requirement)|bo (?:gioi han|yeu cau) dung luong|khong yeu cau dung luong toi thieu|取消流量限制|取消流量要求");
    public record Input(boolean mentioned,boolean remove,boolean ambiguous,ProductDataRequirement requirement) { }
    static Input parse(String text) {
        String value=ProductQuantities.normalize(text);
        if(REMOVE.matcher(value).find())return new Input(true,true,false,null);
        boolean unlimited=UNLIMITED.matcher(value).find();
        var amounts=AMOUNT.matcher(value);List<BigDecimal> values=new ArrayList<>();
        while(amounts.find()) {
            BigDecimal mb=new BigDecimal(amounts.group(1).replace(',','.'));
            if(amounts.group(2).equalsIgnoreCase("GB"))mb=mb.multiply(BigDecimal.valueOf(1024));
            values.add(mb);
        }
        boolean unsupported=Pattern.compile("\\d+\\s*tb\\b|(?:data|dung luong|流量).*(?:at least|toi thieu|至少)").matcher(value).find();
        if(!unlimited&&values.isEmpty())return new Input(unsupported,false,unsupported,null);
        boolean ambiguous=values.size()>1||unlimited&&!values.isEmpty()||values.stream().anyMatch(v->v.signum()<=0||v.compareTo(new BigDecimal("1000000000"))>0);
        return new Input(true,false,ambiguous,ambiguous?null:new ProductDataRequirement(unlimited?null:values.getFirst(),
                DAILY.matcher(value).find()?ProductFacts.DataAllowance.Period.DAILY:ProductFacts.DataAllowance.Period.TOTAL,unlimited));
    }
    public boolean matches(ProductFacts fact) {
        var data=fact.data();
        if(data==null||data.period()!=period)return false;
        if(data.unlimited())return true;
        if(unlimited||data.amount()==null)return false;
        BigDecimal mb=switch(data.unit()){case "MB"->data.amount();case "GB"->data.amount().multiply(BigDecimal.valueOf(1024));default->null;};
        return mb!=null&&mb.compareTo(minimumMb)>=0;
    }
}
