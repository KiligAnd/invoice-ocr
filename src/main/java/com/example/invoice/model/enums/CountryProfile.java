package com.example.invoice.model.enums;

import lombok.Getter;

import java.util.Arrays;

/**
 * 国家/地区档案 动态拼入System Prompt
 * 结构化四段：基础信息/版式/税率规则/笔迹特征 新增国家=新增一个枚举条目 互不影响
 * vatRates供代码侧TaxReconciler勾稽校验 空数组表示该国无固定法定税率不勾稽
 */
@Getter
public enum CountryProfile {

    PH("""
            【国家档案：菲律宾PH】
            基础：日期常见MM/DD/YYYY；语言英文+菲律宾语，可能混排中文手写验货批注；
            版式：CASH INVOICE/Official Receipt，底部固定计税区（VATable Sales/VAT/Net of VAT/Total Amount Due）；
            版式补充（超市小票，SM等热敏票行结构）：
            - 行首长数字串（如31551/2229/125055）为商品编码/PLU，禁止当作数量、单价或金额；
            - 计重商品配对以算术为准：数字行「重量 x 单价」（如1.110 x 599.00）必须配给「行金额≈重量×单价」的那个商品（其品名行紧随数字行下方）；禁止按阅读顺序把数字配给上一行商品——上一行金额与该乘积必然不等，说明数字不属于它；quantity填重量、unit填kg、unit_price填每公斤单价；
              配对示例：票面「1.110 x 599.00」下一行「2229 MU BF SUKIYAKI /KG 664.89」，验算1.110×599=664.89成立，故该商品输出quantity=1.110、unit_price=599.00、amount=664.89；把1.110/599配给上一行商品是典型错误，禁止；
            - 定价商品单行（编码+品名+右端金额）：quantity按票面件数（无标注为1），件数为1时unit_price等于该金额；
            - 同票内相同商品的重复行是多次购买，逐行保留，禁止合并；
            税率规则：VAT发票法定12%：VAT额=不含税净额×12%，含税总额=净额+VAT额+免税额；计税区四行（VATable Sales/VAT/Zero-Rated Sales/VAT-Exempt Sales）必须读全，VAT-Exempt与Zero-Rated合计填入tax_info.exempt_amount（票面无则null）；末位允许±1手写舍入差；non-VAT小商户票无计税区则跳过勾稽；
            笔迹特征：手写8上下圈不封口易误判为9；7带横杠易误判为2；5首横短连笔易误判为1；手写4易误判为6，商品金额为整数比索，计税区两位小数。
            """, new double[]{0.12}),

    CN("""
            【国家档案：中国CN】
            基础：日期yyyy-MM-dd或yyyy年MM月dd日；语言简体中文；
            版式：增值税发票/全电发票多为机打，手写干扰少；
            税率规则：价税分离，常见13%/9%/6%档；总金额取价税合计小写数字，大写仅作校验。
            """, new double[]{0.13, 0.09, 0.06}),

    VN("""
            【国家档案：越南VN】
            基础：日期DD/MM/YYYY；语言越南语，声调字符OCR易错；
            版式：hóa đơn GTGT（VAT发票）含计税区；
            税率规则：VAT常见10%或8%；金额常无千分位直接连写。
            """, new double[]{0.10, 0.08}),

    TH("""
            【国家档案：泰国TH】
            基础：日期DD/MM/YYYY；语言泰文，商品名优先还原通用英文译名；
            版式：Tax Invoice头部含税号；
            税率规则：VAT法定7%；年份可能为佛历，公元=佛历-543（BE2568即2025）。
            """, new double[]{0.07}),

    JP("""
            【国家档案：日本JP】
            基础：日期yyyy/MM/dd；语言日语；和历令和N年=2018+N；金额无小数；
            版式：領収書/請求書，大写金额仅作校验取小写；
            税率规则：消费税10%，餐饮轻减8%，价税分列。
            """, new double[]{0.10, 0.08}),

    US("""
            【国家档案：美国US】
            基础：日期MM/DD/YYYY；语言英文；
            版式：Receipt/Invoice，餐饮小票常见Subtotal/Tax/Tip/Total多级行，总额取最终Total行，Tip单独；
            税率规则：Sales Tax各州不同（0-10%），无全国固定税率不作勾稽；折扣行不计入总额。
            """, new double[]{}),

    AE("""
            【国家档案：阿联酋AE】
            基础：日期DD/MM/YYYY；阿英双语字段取英文行，阿语RTL排版但数字为西式；
            版式：Tax Invoice头部含TRN税号；
            税率规则：VAT法定5%。
            """, new double[]{0.05}),

    ID("""
            【国家档案：印度尼西亚ID】
            基础：日期DD/MM/YYYY；语言印尼语（拉丁字母）；币种印尼盾Rp无小数位，金额一律整数，千分位为点（如1.250.000输出为1250000），禁止输出小数；
            版式：Struk超市小票（Indomaret/Alfamart/Transmart等）、Kuitansi收据、Faktur Pajak税务发票（头部含NPWP税号，价税分离DPP净额+PPN税额）；
            高频字段：Total/Total Bayar应付总额、Subtotal小计、Jumlah/Jml数量、Harga单价、Tunai现金、Kartu刷卡、QRIS扫码支付、Kembali找零、Diskon/Hemat/Promo折扣、PPN增值税、NPWP税号、Service Charge/Biaya Layanan服务费、Pembulatan/RoundDown抹零、SPL：Supermarket Super Indo等连锁品牌；会员积分行（Point等）忽略；
            促销价格结构：Hypermart/AEON/Transmart等超市小票部分商品行会同时打印「原价」与「Hemat促销折扣」两个信息，某些情况下还会单独打印Hemat折扣行。**核心规则：商品明细行的unit_price和amount必须取实付价格（即原价减去Hemat折扣后的值，通常为较小值），禁止使用原价作为unit_price或amount；Hemat促销折扣行禁止作为独立明细行输出**（因为实付价格已包含折扣信息，重复输出会导致金额双重扣减）。若票面上无法区分原价和促销价，取较小值作为unit_price和amount。
            税率规则：PPN法定11%（2025起部分商品12%）；**印尼票据分两种形态处理**：① 超市Struk零售小票（Indomaret/Alfamart/Transmart/AEON/Super Indo等）：明细行和SUBTOTAL/TOTAL均为含税价，底部拆分的DPP/PPN/PAJAK仅为计税信息参考，禁止填入tax_info（tax_info整体置null，禁止臆造净额税额）；② Faktur Pajak正式税务发票：价税分离模式，DPP为不含税净额填入net_amount，PPN为税额填入vat_amount，含税总额=DPP+PPN正常勾稽；餐厅票小计+服务费与PPN分列；服务费为独立明细行；
            排版陷阱：Kembali找零与QRIS/Kartu支付金额行禁止当作消费总额；会员积分行（Point等）忽略；塑料袋kantong plastik收费行按普通商品提取；计重商品（X KG×单价）绑定以乘积等值验证为准；
            """, new double[]{0.11, 0.12}),

    TR("""
            【国家档案：土耳其TR】
            基础：日期DD.MM.YYYY；语言土耳其语（特殊字符ğ/ş/ı/İ/ç/ö/ü）；
            版式：FATURA/e-Arşiv发票头部含VKN税号；Market Fişi超市小票、餐厅adisyon账单；常见字段TOPLAM合计/GENEL TOPLAM最终总额/KDV增值税/MİKTAR数量/BİRİM FİYAT单价/TUTAR金额/İNDİRİM折扣/NAKİT现金；
            金额格式：小数点为逗号、千分位为点，如1.234,56（输出时必须转换为1234.56）；通胀期千位大数常见；
            税率规则：KDV常见20%标准档，另有10%、1%优惠档；同一票可能按档分列Matrah净额与KDV税额；含KDV总额=净额+KDV；
            笔迹特征：手写1带长衬线易误判为7；7常带横杠。
            """, new double[]{0.20, 0.10, 0.01});

    private final String fragment;
    private final double[] vatRates;

    CountryProfile(String fragment, double[] vatRates) {
        this.fragment = fragment;
        this.vatRates = vatRates;
    }

    /**
     * 按国家代码取档案 无档案返回null
     */
    public static CountryProfile of(String country) {
        if (country == null || country.isBlank()) {
            return null;
        }
        return Arrays.stream(values())
                .filter(p -> p.name().equals(country))
                .findFirst()
                .orElse(null);
    }

    /**
     * 取国家提示词片段 高频国家返回专属档案 其余返回通用兜底
     */
    public static String fragmentOf(String country) {
        CountryProfile profile = of(country);
        if (profile == null) {
            return country == null || country.isBlank() ? "" :
                    "【国家：" + country + "】无专属档案，按全球通用规则处理。";
        }
        return profile.getFragment();
    }
}
