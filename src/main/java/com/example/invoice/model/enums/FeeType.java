package com.example.invoice.model.enums;

import com.example.invoice.common.BizException;
import lombok.Getter;

/**
 * 费用类型枚举 前台传入 四选一强校验
 * 每个类型携带精简提示词片段 动态拼入System Prompt
 */
@Getter
public enum FeeType {

    LODGING("住宿费", """
            【费用类型：住宿费】酒店/民宿账单。
            - items为房费及附加费明细行：房费、服务费、城市税、早餐、mini吧等逐行列出；
            - 多晚住宿房费行的quantity=晚数；total_amount取账单实付总额。
            """),

    MEAL("餐饮费", """
            【费用类型：餐饮费】餐厅/咖啡/外卖小票，及超市采购小票。
            - items为菜品饮品明细行，服务费/打包费/小费单独成行；
            - 折扣行按票面标注原样输出，不得摊入其他行；
            - 套餐/组合餐（MENÜ、Set Menu、Combo等）必须合并为一行明细：name为套餐名+包含内容（如「ADANA MENÜ（套餐：阿达纳烤肉+汤+饮品）」），amount为套餐总价；判定锚：子项在票面无独立单价的禁止单独成行，必须并入所属套餐行；仅票面有独立定价的单品才单独成行；
            - name输出格式：机打商品名（中文译名），译名放括号内不重复规格，如COCA COLA 1.5L（可口可乐）、Skyflakes（天空苏打饼干）、Service Charge（服务费）；品牌用国内通用译名，无通用译名的按品类意译，无法确认的保留原文按品类泛译并禁止编造具体品名，禁止丢弃原文。
            """),

    TRANSPORT("交通费", """
            【费用类型：交通费】机票/火车/打车/加油/物流票据。
            - items为票价及附加费行（燃油/保险/服务费等）；
            - name写明行程与班次，如「MNL→CEB 5J567机票」「出租车全程费」；
            - 交通票明细仅提取name与amount两要素：name含行程/班次/费用名，amount为该行金额；quantity/unit/unit_price一律输出null，禁止把升数/人数/里程等计量值填入任何字段。
            """),

    COMMUNICATION("通讯费", """
            【费用类型：通讯费】话费充值/电话账单/宽带网络/流量卡票据。
            - items为通讯费用行：充值、月租、宽带费、漫游费等；
            - name写明运营商与费用事项，如「Globe话费充值」「Turkcell宽带月租」；
            - 充值/账单/宽带类明细仅提取name与amount，quantity/unit/unit_price一律输出null，禁止把天数/流量值/号码数量填入任何字段；若票据为通讯设备或配件购买（手机/数据线等实物），按票面输出数量与单价。
            """),

    LIVING("生活费", """
            【费用类型：生活费】超市/杂货/百货采购小票、生活日用开支与居家账单（水电燃气/物业/网络等）。
            - 超市/杂货采购：items逐行列出商品（含计重散售与规格装，行结构规则见国家档案）；计价行（数量×单价）与商品的绑定一律以乘积等值验证为准，无印刷计价信息的商品quantity=1、unit_price=总价；name输出机打商品名（中文译名）；折扣行按票面原样输出；同票相同商品重复行为多次购买，逐行保留；
            - 居家账单：items按费用项列行（电费/水费/燃气/物业费/服务费等），name含计费期间（如「2026年3月电费」）；用量×单价有则按票面提取，无则null；账单的表底读数、滞纳金说明等辅助信息不提取；
            - total_amount取应付总额（含税），禁止取实收现金或找零。
            """),

    MATERIAL("材料费", """
            【费用类型：材料费】五金/建材/耗材采购票据，多为手写潦草英文+中文验货批注。
            - name定名优先级：手写中文验货批注＞英文词根语义＞型号编码，输出「型号+规格+标准中文物料名」，如「WH822-3H 80规格 焊接铰链（对装）」；
            - 禁止照搬潦草拼写与乱码（Cutttr→美工刀、Hingel→合页、par为单位pair非物料名）；
            - 五金件/工具/耗材/包装辅料逐行拆分，不得合并。
            """),

    OTHER("其它", """
            【费用类型：其它（非标凭证）】电商订单截图（淘宝/天猫/京东/拼多多等）、支付账单、快递单、各类无固定版式收据。
            - 金额铁律：total_amount只取「实付款/实付金额」（优惠后实际支付），禁止取订单原价或商品总价；每行amount取该商品实付金额（优惠已分摊其中）；禁止输出负数优惠行；
            - 优惠口径：原价×数量与实付不等时，unit_price必须用实付口径（实付金额÷数量），禁止用原价单价；
            - 数量：无数量标注的单行交易quantity=1、unit_price=amount；
            - tax_info：非标凭证（订单/账单截图，票面无税率税额栏）输出null；实为标准发票（有税率/税额栏的价税分离结构）则正常提取tax_info；
            - 界面干扰忽略：手机状态栏（时间/电量）、App导航栏、客服/评价按钮、二维码、广告横幅、头像昵称；
            - 隐私不提取：收货人姓名、电话、详细收货地址；
            - 一图多订单：图内含多笔独立订单时逐订单输出invoices[]独立节点（各自的date/items/total_amount），单订单多商品仍为一个节点；
            - 日期取「付款时间」（与下单时间不一致时以付款为准）；中文商品名直接输出无需译名。
            """);

    private final String label;
    private final String fragment;

    FeeType(String label, String fragment) {
        this.label = label;
        this.fragment = fragment;
    }

    /**
     * 按中文名或枚举名解析 非法值直接抛业务异常
     */
    public static FeeType of(String input) {
        if (input != null) {
            for (FeeType type : values()) {
                if (type.label.equals(input) || type.name().equalsIgnoreCase(input)) {
                    return type;
                }
            }
        }
        throw new BizException("费用类型不合法：" + input + "，仅支持 LODGING(住宿费)/MEAL(餐饮费)/TRANSPORT(交通费)/MATERIAL(材料费)/COMMUNICATION(通讯费)/LIVING(生活费)/OTHER(其它)");
    }
}
