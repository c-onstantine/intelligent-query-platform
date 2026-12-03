-- ============================================================
-- IQP 智能问数平台 — 电商演示库（2026-12 版）
-- 数据库类型：PostgreSQL 14+
-- 目标库名：iqp_demo（建议独立库，不要建在 IQP 元数据库 public 下）
-- 场景：电商销售分析（多表关联 / 时间序列 / 分类维度 / 五种指标类型）
-- 数据窗口：2025-01-01 ~ 2026-11-30（以 2026-12-03 为“今天”设计）
-- 生成方式：全部使用确定性公式，不依赖 random()，重复导入结果一致
-- 配套教程：docs/2026-12-01-iqp-demo-guide.md
--
-- 用法：
--   psql -U iqp -d iqp_demo -f docs/iqp_demo_data.sql
--   或在 pgAdmin / DBeaver 中打开 iqp_demo，整段执行
--
-- 设计要点：
--   1. 订单金额不是随机数，而是“明细汇总 → 订单优惠 → 运费 → 实付”的勾稽链
--   2. 支付、发货、退款、评价都按订单状态派生，跨表口径能对上
--   3. 商品只挂二级分类，保留“商品 → 分类”的业务语义
--   4. 时间覆盖完整自然年 + 当前年至今，支持近 30 天、上月、今年、YTD、同比/环比；当月（2026-12）无数据，用于验证空结果
-- ============================================================

BEGIN;

-- 清理（只影响本库这 12 张演示表；不要在生产库执行）
DROP TABLE IF EXISTS refunds CASCADE;
DROP TABLE IF EXISTS inventory CASCADE;
DROP TABLE IF EXISTS reviews CASCADE;
DROP TABLE IF EXISTS shipments CASCADE;
DROP TABLE IF EXISTS payments CASCADE;
DROP TABLE IF EXISTS order_items CASCADE;
DROP TABLE IF EXISTS orders CASCADE;
DROP TABLE IF EXISTS customers CASCADE;
DROP TABLE IF EXISTS products CASCADE;
DROP TABLE IF EXISTS categories CASCADE;
DROP TABLE IF EXISTS warehouses CASCADE;
DROP TABLE IF EXISTS suppliers CASCADE;

-- ============================================================
-- 1. 商品分类表（categories）
-- ============================================================
CREATE TABLE categories (
    id          SERIAL PRIMARY KEY,
    name        VARCHAR(50) NOT NULL,
    parent_id   INTEGER,
    level       SMALLINT NOT NULL DEFAULT 1,
    sort_order  INTEGER DEFAULT 0
);

COMMENT ON TABLE categories IS '商品分类维度表（两级自关联），粒度：一行一个分类。作为维度：一级/二级分类、分类名称';
COMMENT ON COLUMN categories.id IS '分类ID，主键';
COMMENT ON COLUMN categories.name IS '分类名称，如 数码电子、手机通讯';
COMMENT ON COLUMN categories.parent_id IS '上级分类ID，关联 categories.id；NULL 表示一级分类';
COMMENT ON COLUMN categories.level IS '分类层级：1=一级分类 2=二级分类';
COMMENT ON COLUMN categories.sort_order IS '展示排序号，数值越小越靠前';

-- ============================================================
-- 2. 商品表（products）
-- ============================================================
CREATE TABLE products (
    id            SERIAL PRIMARY KEY,
    name          VARCHAR(100) NOT NULL,
    category_id   INTEGER NOT NULL REFERENCES categories(id),
    brand         VARCHAR(50),
    price         NUMERIC(10,2) NOT NULL,
    cost          NUMERIC(10,2) NOT NULL,
    stock         INTEGER DEFAULT 0,
    unit          VARCHAR(20) DEFAULT '件',
    status        SMALLINT NOT NULL DEFAULT 1,
    create_date   DATE NOT NULL,
    update_date   DATE
);

COMMENT ON TABLE products IS '商品维度表，粒度：一行一个商品。作为维度：品牌、分类、商品状态；可配置度量：平均售价=AVG(price)、商品库存=SUM(stock)';
COMMENT ON COLUMN products.id IS '商品ID，主键';
COMMENT ON COLUMN products.name IS '商品名称，形如 商品-1';
COMMENT ON COLUMN products.category_id IS '所属二级分类ID，关联 categories.id（演示数据只挂 level=2 的分类）';
COMMENT ON COLUMN products.brand IS '品牌名称，如 华为、小米';
COMMENT ON COLUMN products.price IS '商品售价（元）';
COMMENT ON COLUMN products.cost IS '商品成本价（元），用于毛利测算';
COMMENT ON COLUMN products.stock IS '商品维度的当前库存数量（件），等于该商品在所有仓库的 inventory.stock 合计';
COMMENT ON COLUMN products.unit IS '计量单位，默认 件';
COMMENT ON COLUMN products.status IS '商品状态：1=在售 0=下架';
COMMENT ON COLUMN products.create_date IS '商品上架日期';
COMMENT ON COLUMN products.update_date IS '最近更新日期';

-- ============================================================
-- 3. 客户表（customers）
-- ============================================================
CREATE TABLE customers (
    id            SERIAL PRIMARY KEY,
    name          VARCHAR(50) NOT NULL,
    gender        SMALLINT NOT NULL,
    age           INTEGER,
    region        VARCHAR(20) NOT NULL,
    city          VARCHAR(50) NOT NULL,
    phone         VARCHAR(20),
    email         VARCHAR(100),
    register_date DATE NOT NULL,
    vip_level     SMALLINT DEFAULT 0,
    member_points INTEGER DEFAULT 0,
    status        SMALLINT NOT NULL DEFAULT 1
);

COMMENT ON TABLE customers IS '客户维度表，粒度：一行一个客户。作为维度：性别、年龄段、大区、城市、会员等级、注册日期；可配置度量：客户数=COUNT(id)';
COMMENT ON COLUMN customers.id IS '客户ID，主键';
COMMENT ON COLUMN customers.name IS '客户姓名';
COMMENT ON COLUMN customers.gender IS '性别：1=男 2=女';
COMMENT ON COLUMN customers.age IS '年龄（岁）';
COMMENT ON COLUMN customers.region IS '所属大区：华东/华北/华南/西南/华中/西北/东北';
COMMENT ON COLUMN customers.city IS '所在城市（与所属大区一致）';
COMMENT ON COLUMN customers.phone IS '联系电话，可用于列级权限 MASK 演示';
COMMENT ON COLUMN customers.email IS '电子邮箱，可用于列级权限 DENY 演示';
COMMENT ON COLUMN customers.register_date IS '注册日期，可作为时间维度';
COMMENT ON COLUMN customers.vip_level IS '会员等级：0=普通 1=银卡 2=金卡 3=钻石';
COMMENT ON COLUMN customers.member_points IS '会员积分余额';
COMMENT ON COLUMN customers.status IS '账户状态：1=正常 0=冻结';

-- ============================================================
-- 4. 仓库表（warehouses）
-- ============================================================
CREATE TABLE warehouses (
    id          SERIAL PRIMARY KEY,
    name        VARCHAR(50) NOT NULL,
    region      VARCHAR(20) NOT NULL,
    city        VARCHAR(50) NOT NULL,
    address     VARCHAR(200),
    manager     VARCHAR(50)
);

COMMENT ON TABLE warehouses IS '仓库维度表，粒度：一行一个仓库。作为维度：仓库、所属大区；与 inventory 组合分析库存分布';
COMMENT ON COLUMN warehouses.id IS '仓库ID，主键';
COMMENT ON COLUMN warehouses.name IS '仓库名称，如 华东一号仓';
COMMENT ON COLUMN warehouses.region IS '所属大区：华东/华北/华南/西南/华中/西北/东北';
COMMENT ON COLUMN warehouses.city IS '所在城市';
COMMENT ON COLUMN warehouses.address IS '仓库详细地址';
COMMENT ON COLUMN warehouses.manager IS '仓库负责人姓名';

-- ============================================================
-- 5. 供应商表（suppliers）
-- ============================================================
CREATE TABLE suppliers (
    id          SERIAL PRIMARY KEY,
    name        VARCHAR(100) NOT NULL,
    contact     VARCHAR(50),
    phone       VARCHAR(20),
    region      VARCHAR(20),
    city        VARCHAR(50),
    category    VARCHAR(50),
    cooperation_level SMALLINT DEFAULT 1
);

COMMENT ON TABLE suppliers IS '供应商维度表，粒度：一行一个供应商。作为维度：所属大区、主营品类、合作级别';
COMMENT ON COLUMN suppliers.id IS '供应商ID，主键';
COMMENT ON COLUMN suppliers.name IS '供应商名称，形如 供应商-1';
COMMENT ON COLUMN suppliers.contact IS '联系人姓名';
COMMENT ON COLUMN suppliers.phone IS '联系电话';
COMMENT ON COLUMN suppliers.region IS '所属大区';
COMMENT ON COLUMN suppliers.city IS '所在城市';
COMMENT ON COLUMN suppliers.category IS '主营品类，对应 categories 表的一级分类名称';
COMMENT ON COLUMN suppliers.cooperation_level IS '合作级别：1=普通 2=核心 3=战略';

-- ============================================================
-- 6. 订单表（orders）
-- ============================================================
CREATE TABLE orders (
    id              SERIAL PRIMARY KEY,
    order_no        VARCHAR(30) NOT NULL UNIQUE,
    customer_id     INTEGER NOT NULL REFERENCES customers(id),
    order_date      DATE NOT NULL,
    total_amount    NUMERIC(12,2) NOT NULL,
    discount_amount NUMERIC(12,2) DEFAULT 0,
    pay_amount      NUMERIC(12,2) NOT NULL,
    freight         NUMERIC(10,2) DEFAULT 0,
    status          SMALLINT NOT NULL,
    payment_method  VARCHAR(20),
    channel         VARCHAR(20),
    region          VARCHAR(20),
    remark          TEXT
);

COMMENT ON TABLE orders IS '订单事实表，粒度：一行一个订单。核心度量：GMV=SUM(total_amount)、实付金额=SUM(pay_amount)、订单数=COUNT(id)；核心维度：下单日期、订单状态、下单渠道、支付方式、大区';
COMMENT ON COLUMN orders.id IS '订单ID，主键，也是订单模型的粒度键（主实体）';
COMMENT ON COLUMN orders.order_no IS '订单编号，形如 ORD0000000001，唯一';
COMMENT ON COLUMN orders.customer_id IS '下单客户ID，关联 customers.id';
COMMENT ON COLUMN orders.order_date IS '下单日期，时间维度，用于趋势、同比环比分析';
COMMENT ON COLUMN orders.total_amount IS '商品总金额（元），等于该订单所有 order_items.amount 之和';
COMMENT ON COLUMN orders.discount_amount IS '订单级优惠金额（元），按订单金额的 5% 生成，部分订单为 0';
COMMENT ON COLUMN orders.pay_amount IS '实付金额（元）= total_amount - discount_amount + freight';
COMMENT ON COLUMN orders.freight IS '运费（元），0/10/18 三档';
COMMENT ON COLUMN orders.status IS '订单状态：1=待付款 2=已付款 3=已发货 4=已完成 5=已取消 6=退款中 7=已退款';
COMMENT ON COLUMN orders.payment_method IS '支付方式：alipay=支付宝 wechat=微信 credit_card=信用卡 bank_transfer=银行转账';
COMMENT ON COLUMN orders.channel IS '下单渠道：app=App web=网页 mini_program=小程序 third_party=第三方';
COMMENT ON COLUMN orders.region IS '下单地区（大区），与下单客户所属大区一致';
COMMENT ON COLUMN orders.remark IS '订单备注：加急发货/开发票，无备注为 NULL';

-- ============================================================
-- 7. 订单明细表（order_items）
-- ============================================================
CREATE TABLE order_items (
    id          SERIAL PRIMARY KEY,
    order_id    INTEGER NOT NULL REFERENCES orders(id),
    product_id  INTEGER NOT NULL REFERENCES products(id),
    quantity    INTEGER NOT NULL,
    unit_price  NUMERIC(10,2) NOT NULL,
    discount    NUMERIC(10,2) DEFAULT 0,
    amount      NUMERIC(12,2) NOT NULL
);

COMMENT ON TABLE order_items IS '订单明细事实表，粒度：一行一个订单行（单个订单含 1-5 个商品）。核心度量：销量=SUM(quantity)、销售额=SUM(amount)；核心维度：商品、所属订单';
COMMENT ON COLUMN order_items.id IS '明细ID，主键，也是明细模型的粒度键（主实体）';
COMMENT ON COLUMN order_items.order_id IS '所属订单ID，关联 orders.id';
COMMENT ON COLUMN order_items.product_id IS '商品ID，关联 products.id，商品维度的关联键';
COMMENT ON COLUMN order_items.quantity IS '购买数量（件），销量度量的统计列';
COMMENT ON COLUMN order_items.unit_price IS '成交单价（元），取自 products.price';
COMMENT ON COLUMN order_items.discount IS '单品优惠金额（元），为行金额的 10%，部分行为 0';
COMMENT ON COLUMN order_items.amount IS '行小计金额（元）= 购买数量 × 成交单价 - 单品优惠，销售额度量的统计列';

-- ============================================================
-- 8. 支付记录表（payments）
-- ============================================================
CREATE TABLE payments (
    id            SERIAL PRIMARY KEY,
    order_id      INTEGER NOT NULL REFERENCES orders(id),
    payment_method VARCHAR(20) NOT NULL,
    amount        NUMERIC(12,2) NOT NULL,
    status        SMALLINT NOT NULL,
    payment_time  TIMESTAMP NOT NULL
);

COMMENT ON TABLE payments IS '支付流水事实表，粒度：一行一次支付尝试。核心度量：支付金额=SUM(amount)（口径 status=1）、支付笔数=COUNT(id)；核心维度：支付方式、支付状态、支付日期';
COMMENT ON COLUMN payments.id IS '支付流水ID，主键';
COMMENT ON COLUMN payments.order_id IS '关联订单ID，关联 orders.id';
COMMENT ON COLUMN payments.payment_method IS '支付方式：alipay/wechat/credit_card/bank_transfer';
COMMENT ON COLUMN payments.amount IS '支付金额（元），成功记录等于订单实付金额';
COMMENT ON COLUMN payments.status IS '支付结果：1=成功 0=失败；失败记录只用于演示支付成功率';
COMMENT ON COLUMN payments.payment_time IS '支付时间，精确到分钟';

-- ============================================================
-- 9. 物流发货表（shipments）
-- ============================================================
CREATE TABLE shipments (
    id           SERIAL PRIMARY KEY,
    order_id     INTEGER NOT NULL REFERENCES orders(id),
    ship_date    DATE NOT NULL,
    receive_date DATE,
    carrier      VARCHAR(30),
    region       VARCHAR(20),
    status       SMALLINT NOT NULL
);

COMMENT ON TABLE shipments IS '物流发货事实表，粒度：一行一次发货。核心度量：发货单数=COUNT(id)、已签收数=COUNT(*) FILTER (WHERE status=3)；核心维度：承运商、收货大区、发货日期';
COMMENT ON COLUMN shipments.id IS '发货单ID，主键';
COMMENT ON COLUMN shipments.order_id IS '关联订单ID，关联 orders.id';
COMMENT ON COLUMN shipments.ship_date IS '发货日期';
COMMENT ON COLUMN shipments.receive_date IS '签收日期，未签收为 NULL';
COMMENT ON COLUMN shipments.carrier IS '承运商：顺丰/中通/圆通/韵达/京东';
COMMENT ON COLUMN shipments.region IS '收货地区（大区）';
COMMENT ON COLUMN shipments.status IS '物流状态：1=已发货 2=运输中 3=已签收 4=异常';

-- ============================================================
-- 10. 商品评价表（reviews）
-- ============================================================
CREATE TABLE reviews (
    id          SERIAL PRIMARY KEY,
    product_id  INTEGER NOT NULL REFERENCES products(id),
    customer_id INTEGER NOT NULL REFERENCES customers(id),
    order_id    INTEGER REFERENCES orders(id),
    rating      SMALLINT NOT NULL,
    content     TEXT,
    review_date DATE NOT NULL
);

COMMENT ON TABLE reviews IS '商品评价事实表，粒度：一行一条评价。核心度量：评价数=COUNT(id)、平均评分=AVG(rating)、好评数=COUNT(*) FILTER (WHERE rating>=4)；核心维度：商品、评分、评价日期';
COMMENT ON COLUMN reviews.id IS '评价ID，主键';
COMMENT ON COLUMN reviews.product_id IS '被评价商品ID，关联 products.id';
COMMENT ON COLUMN reviews.customer_id IS '评价客户ID，关联 customers.id';
COMMENT ON COLUMN reviews.order_id IS '关联订单ID，关联 orders.id';
COMMENT ON COLUMN reviews.rating IS '评分：1-5 分，5 分为最高，平均评分度量的统计列';
COMMENT ON COLUMN reviews.content IS '评价内容文本';
COMMENT ON COLUMN reviews.review_date IS '评价日期';

-- ============================================================
-- 11. 库存快照表（inventory）
-- ============================================================
CREATE TABLE inventory (
    id          SERIAL PRIMARY KEY,
    product_id  INTEGER NOT NULL REFERENCES products(id),
    warehouse_id INTEGER NOT NULL REFERENCES warehouses(id),
    stock       INTEGER NOT NULL DEFAULT 0,
    reserved    INTEGER DEFAULT 0,
    update_date DATE NOT NULL
);

COMMENT ON TABLE inventory IS '库存快照事实表，粒度：一行一个商品在一个仓库的某日快照。演示库只保留 2026-11-30 一期快照，避免跨日期 SUM 重复计算';
COMMENT ON COLUMN inventory.id IS '快照ID，主键';
COMMENT ON COLUMN inventory.product_id IS '商品ID，关联 products.id';
COMMENT ON COLUMN inventory.warehouse_id IS '仓库ID，关联 warehouses.id';
COMMENT ON COLUMN inventory.stock IS '库存数量（件），库存量度量的统计列';
COMMENT ON COLUMN inventory.reserved IS '预留（占用）库存数量（件）';
COMMENT ON COLUMN inventory.update_date IS '库存快照日期，固定为 2026-11-30';

-- ============================================================
-- 12. 退款记录表（refunds）
-- ============================================================
CREATE TABLE refunds (
    id            SERIAL PRIMARY KEY,
    order_id      INTEGER NOT NULL REFERENCES orders(id),
    customer_id   INTEGER NOT NULL REFERENCES customers(id),
    refund_amount NUMERIC(12,2) NOT NULL,
    reason        VARCHAR(200),
    status        SMALLINT NOT NULL,
    refund_date   DATE NOT NULL
);

COMMENT ON TABLE refunds IS '退款事实表，粒度：一行一张退款单。核心度量：退款金额=SUM(refund_amount)（口径 status=2）、退款单数=COUNT(id)；核心维度：退款状态、退款原因、退款日期';
COMMENT ON COLUMN refunds.id IS '退款单ID，主键';
COMMENT ON COLUMN refunds.order_id IS '关联订单ID，关联 orders.id';
COMMENT ON COLUMN refunds.customer_id IS '申请退款客户ID，关联 customers.id';
COMMENT ON COLUMN refunds.refund_amount IS '退款金额（元），演示数据为订单实付金额的全额退款';
COMMENT ON COLUMN refunds.reason IS '退款原因：商品质量问题/物流损坏/七天无理由/与描述不符/发错货/不喜欢';
COMMENT ON COLUMN refunds.status IS '退款状态：1=申请中 2=已退款 3=已拒绝';
COMMENT ON COLUMN refunds.refund_date IS '退款日期';

-- ============================================================
-- 数据生成（全确定性，不调用 random()）
-- ============================================================

-- 1. 商品分类：8 个一级分类 + 22 个二级分类，共 30 行
INSERT INTO categories (name, parent_id, level, sort_order) VALUES
('数码电子', NULL, 1, 1),
('家用电器', NULL, 1, 2),
('服饰鞋包', NULL, 1, 3),
('美妆护肤', NULL, 1, 4),
('食品生鲜', NULL, 1, 5),
('家居家装', NULL, 1, 6),
('运动户外', NULL, 1, 7),
('图书文娱', NULL, 1, 8),
('手机通讯', 1, 2, 1),
('电脑办公', 1, 2, 2),
('影音娱乐', 1, 2, 3),
('厨房电器', 2, 2, 1),
('生活电器', 2, 2, 2),
('个护清洁', 2, 2, 3),
('男装', 3, 2, 1),
('女装', 3, 2, 2),
('鞋靴', 3, 2, 3),
('箱包', 3, 2, 4),
('面部护理', 4, 2, 1),
('彩妆', 4, 2, 2),
('香水', 4, 2, 3),
('休闲零食', 5, 2, 1),
('生鲜水果', 5, 2, 2),
('粮油调味', 5, 2, 3),
('床品套件', 6, 2, 1),
('收纳整理', 6, 2, 2),
('运动服饰', 7, 2, 1),
('健身器材', 7, 2, 2),
('图书', 8, 2, 1),
('文具', 8, 2, 2);

-- 2. 商品：200 个，只挂二级分类（9~30）
WITH base AS (
    SELECT g.id,
           ROUND((50 + ((g.id * 137) % 4900) + ((g.id * 17) % 100) / 100.0)::numeric, 2) AS price
    FROM generate_series(1, 200) AS g(id)
)
INSERT INTO products (name, category_id, brand, price, cost, stock, unit, status, create_date, update_date)
SELECT
    '商品-' || b.id,
    9 + ((b.id - 1) % 22),
    (ARRAY['华为','小米','苹果','联想','戴尔','海尔','美的','格力','耐克','阿迪达斯','欧莱雅','雅诗兰黛','三只松鼠','良品铺子','罗技','索尼','松下','飞利浦','安踏','李宁'])[1 + ((b.id - 1) % 20)],
    b.price,
    ROUND((b.price * (0.55 + ((b.id % 20)::numeric / 100)))::numeric, 2),
    50 + ((b.id * 97) % 5000),
    '件',
    CASE WHEN b.id % 20 = 0 THEN 0 ELSE 1 END,
    DATE '2024-01-01' + ((b.id * 3) % 365),
    DATE '2026-11-01' + (b.id % 30)
FROM base b;

-- 3. 仓库：10 个，覆盖 7 个大区
INSERT INTO warehouses (name, region, city, address, manager) VALUES
('华东一号仓', '华东', '上海', '上海市嘉定区物流园区A区', '张伟'),
('华东二号仓', '华东', '杭州', '杭州市余杭区仓前街道', '李娜'),
('华北中心仓', '华北', '北京', '北京市大兴区黄村物流园', '王强'),
('华北二号仓', '华北', '天津', '天津市武清区京滨工业园', '刘洋'),
('华南一号仓', '华南', '广州', '广州市黄埔区开发大道', '陈静'),
('华南二号仓', '华南', '深圳', '深圳市宝安区福永街道', '赵磊'),
('西南中心仓', '西南', '成都', '成都市龙泉驿区车城东七路', '杨梅'),
('华中一号仓', '华中', '武汉', '武汉市东西湖区走马岭', '周涛'),
('西北中心仓', '西北', '西安', '西安市未央区三桥新街', '吴芳'),
('东北中心仓', '东北', '沈阳', '沈阳市沈北新区虎石台', '孙鹏');

-- 4. 供应商：50 个
WITH region_city(rn, region, cities) AS (
    VALUES
    (1, '华东', ARRAY['上海','杭州','南京','苏州']::text[]),
    (2, '华北', ARRAY['北京','天津','济南','青岛']::text[]),
    (3, '华南', ARRAY['广州','深圳','厦门','福州']::text[]),
    (4, '西南', ARRAY['成都','重庆','昆明','贵阳']::text[]),
    (5, '华中', ARRAY['武汉','长沙','郑州','合肥']::text[]),
    (6, '西北', ARRAY['西安','兰州','银川','乌鲁木齐']::text[]),
    (7, '东北', ARRAY['沈阳','大连','长春','哈尔滨']::text[])
),
base AS (
    SELECT g.id, rc.region, rc.cities
    FROM generate_series(1, 50) AS g(id)
    JOIN region_city rc ON rc.rn = 1 + ((g.id - 1) % 7)
)
INSERT INTO suppliers (name, contact, phone, region, city, category, cooperation_level)
SELECT
    '供应商-' || b.id,
    (ARRAY['张','李','王','刘','陈','杨','赵','黄','周','吴','徐','孙','胡','朱','高','林','何','郭','马','罗'])[1 + ((b.id - 1) % 20)] || '经理',
    '139' || lpad(((b.id * 6151) % 100000000)::text, 8, '0'),
    b.region,
    b.cities[1 + (((b.id - 1) / 7) % 4)],
    (ARRAY['数码电子','家用电器','服饰鞋包','美妆护肤','食品生鲜','家居家装','运动户外','图书文娱'])[1 + ((b.id - 1) % 8)],
    CASE WHEN b.id % 10 >= 8 THEN 3 WHEN b.id % 10 >= 4 THEN 2 ELSE 1 END
FROM base b;

-- 5. 客户：5000 个，地区与城市保持一致
WITH region_city(rn, region, cities) AS (
    VALUES
    (1, '华东', ARRAY['上海','杭州','南京','苏州']::text[]),
    (2, '华北', ARRAY['北京','天津','济南','青岛']::text[]),
    (3, '华南', ARRAY['广州','深圳','厦门','福州']::text[]),
    (4, '西南', ARRAY['成都','重庆','昆明','贵阳']::text[]),
    (5, '华中', ARRAY['武汉','长沙','郑州','合肥']::text[]),
    (6, '西北', ARRAY['西安','兰州','银川','乌鲁木齐']::text[]),
    (7, '东北', ARRAY['沈阳','大连','长春','哈尔滨']::text[])
),
base AS (
    SELECT g.id, rc.region, rc.cities
    FROM generate_series(1, 5000) AS g(id)
    JOIN region_city rc ON rc.rn = 1 + ((g.id - 1) % 7)
)
INSERT INTO customers (name, gender, age, region, city, phone, email, register_date, vip_level, member_points, status)
SELECT
    (ARRAY['张','李','王','刘','陈','杨','赵','黄','周','吴','徐','孙','胡','朱','高','林','何','郭','马','罗','梁','宋','唐','许','韩','冯','邓','曹','曾','彭'])[1 + ((b.id - 1) % 30)]
    || (ARRAY['伟','芳','娜','秀英','敏','静','丽','强','磊','军','洋','勇','艳','杰','娟','涛','明','超','秀兰','霞','平','刚','桂英'])[1 + ((b.id - 1) % 23)],
    CASE WHEN b.id % 2 = 1 THEN 1 ELSE 2 END,
    18 + ((b.id * 13) % 50),
    b.region,
    b.cities[1 + (((b.id - 1) / 7) % 4)],
    '138' || lpad(((b.id * 7919) % 100000000)::text, 8, '0'),
    'user' || b.id || '@example.com',
    DATE '2023-01-01' + ((b.id * 11) % 1095),
    CASE WHEN b.id % 100 >= 95 THEN 3 WHEN b.id % 100 >= 80 THEN 2 WHEN b.id % 100 >= 45 THEN 1 ELSE 0 END,
    (b.id * 37) % 10000,
    CASE WHEN b.id % 50 = 0 THEN 0 ELSE 1 END
FROM base b;

-- 6. 订单：20000 单，均匀覆盖 2025-01-01 ~ 2026-11-30（699 天）
--    金额先占位，等明细生成后再回填，保证 order.total_amount = SUM(order_items.amount)
WITH base AS (
    SELECT g.id,
           1 + ((g.id - 1) % 5000) AS customer_id,
           DATE '2025-01-01' + (((g.id - 1) * 699) / 20000) AS order_date,
           (g.id - 1) % 100 AS m,
           (ARRAY['alipay','wechat','credit_card','bank_transfer'])[1 + ((g.id - 1) % 4)] AS payment_method,
           (ARRAY['app','web','mini_program','third_party'])[1 + (((g.id - 1) / 4) % 4)] AS channel
    FROM generate_series(1, 20000) AS g(id)
),
typed AS (
    SELECT b.*,
           CASE
               WHEN b.m < 3  THEN 1
               WHEN b.m < 8  THEN 2
               WHEN b.m < 15 THEN 3
               WHEN b.m < 85 THEN 4
               WHEN b.m < 90 THEN 5
               WHEN b.m < 94 THEN 6
               ELSE 7
           END AS status,
           CASE
               WHEN b.id % 10 = 0 THEN '加急发货'
               WHEN b.id % 10 = 1 THEN '开发票'
               ELSE NULL
           END AS remark
    FROM base b
)
INSERT INTO orders (order_no, customer_id, order_date, total_amount, discount_amount, pay_amount, freight, status, payment_method, channel, region, remark)
SELECT
    'ORD' || lpad(t.id::text, 10, '0'),
    t.customer_id,
    t.order_date,
    0, 0, 0, 0,
    t.status,
    t.payment_method,
    t.channel,
    c.region,
    t.remark
FROM typed t
JOIN customers c ON c.id = t.customer_id;

-- 7. 订单明细：每单 1~5 行，共 60000 行
WITH line AS (
    SELECT o.id AS order_id,
           s.seq,
           1 + ((o.id * 37 + s.seq * 13) % 200) AS product_id,
           1 + ((o.id + s.seq * 3) % 4) AS quantity
    FROM orders o
    CROSS JOIN LATERAL generate_series(1, 1 + ((o.id - 1) % 5)) AS s(seq)
),
priced AS (
    SELECT l.*, p.price,
           ROUND((p.price * l.quantity)::numeric, 2) AS gross
    FROM line l
    JOIN products p ON p.id = l.product_id
),
discounted AS (
    SELECT pr.*,
           CASE WHEN (pr.order_id + pr.seq) % 4 = 0
                THEN ROUND((pr.gross * 0.10)::numeric, 2)
                ELSE 0
           END AS discount
    FROM priced pr
)
INSERT INTO order_items (order_id, product_id, quantity, unit_price, discount, amount)
SELECT order_id, product_id, quantity, price, discount,
       ROUND((gross - discount)::numeric, 2)
FROM discounted;

-- 8. 回填订单金额：明细汇总 → 订单优惠 → 运费 → 实付
WITH sums AS (
    SELECT order_id, ROUND(SUM(amount)::numeric, 2) AS goods_amount
    FROM order_items
    GROUP BY order_id
),
calc AS (
    SELECT order_id,
           goods_amount,
           CASE WHEN order_id % 10 IN (0, 1)
                THEN ROUND((goods_amount * 0.05)::numeric, 2)
                ELSE 0
           END AS discount_amount,
           CASE WHEN order_id % 17 = 0 THEN 18.00
                WHEN order_id % 5 = 0 THEN 10.00
                ELSE 0
           END AS freight
    FROM sums
)
UPDATE orders o
SET total_amount = c.goods_amount,
    discount_amount = c.discount_amount,
    freight = c.freight,
    pay_amount = ROUND((c.goods_amount - c.discount_amount + c.freight)::numeric, 2)
FROM calc c
WHERE o.id = c.order_id;

-- 9. 支付记录：已付款及之后的订单有 1 条成功记录；2% 的订单再补 1 条失败尝试
INSERT INTO payments (order_id, payment_method, amount, status, payment_time)
SELECT o.id,
       o.payment_method,
       o.pay_amount,
       1,
       (o.order_date + TIME '10:00') + ((o.id % 60) * INTERVAL '1 minute')
FROM orders o
WHERE o.status IN (2, 3, 4, 6, 7)
UNION ALL
SELECT o.id,
       o.payment_method,
       o.pay_amount,
       0,
       (o.order_date + TIME '09:30') + ((o.id % 60) * INTERVAL '1 minute')
FROM orders o
WHERE o.status IN (2, 3, 4, 6, 7)
  AND o.id % 50 = 0;

-- 10. 物流发货：已发货及之后的订单有 1 条发货记录
INSERT INTO shipments (order_id, ship_date, receive_date, carrier, region, status)
SELECT o.id,
       o.order_date + (1 + (o.id % 3)),
       CASE WHEN o.status IN (4, 6, 7)
            THEN o.order_date + (3 + (o.id % 5))
            ELSE NULL
       END,
       (ARRAY['顺丰','中通','圆通','韵达','京东'])[1 + (o.id % 5)],
       o.region,
       CASE
           WHEN o.status = 7 AND o.id % 10 = 0 THEN 4
           WHEN o.status IN (4, 6, 7) THEN 3
           ELSE 2
       END
FROM orders o
WHERE o.status IN (3, 4, 6, 7);

-- 11. 商品评价：已完成订单中 40% 有评价，共 5600 条
WITH picked AS (
    SELECT o.id AS order_id,
           o.customer_id,
           o.order_date,
           (SELECT oi.product_id FROM order_items oi
            WHERE oi.order_id = o.id ORDER BY oi.id LIMIT 1) AS product_id
    FROM orders o
    WHERE o.status = 4
      AND (o.id % 5) < 2
)
INSERT INTO reviews (product_id, customer_id, order_id, rating, content, review_date)
SELECT p.product_id,
       p.customer_id,
       p.order_id,
       CASE
           WHEN p.order_id % 100 < 50 THEN 5
           WHEN p.order_id % 100 < 80 THEN 4
           WHEN p.order_id % 100 < 92 THEN 3
           WHEN p.order_id % 100 < 98 THEN 2
           ELSE 1
       END,
       (ARRAY['质量很好，物流很快！','性价比不错，会回购','包装很好，产品满意','一般般，还行','有点小瑕疵但整体可以','非常推荐给大家','第二次购买了，品质稳定','发货有点慢但东西不错','价格实惠质量过关','客服态度好解决问题快'])[1 + (p.order_id % 10)],
       p.order_date + (1 + (p.order_id % 7))
FROM picked p;

-- 12. 库存快照：200 商品 × 10 仓库 = 2000 行，快照日 2026-11-30
WITH base AS (
    SELECT p.id AS product_id,
           w.id AS warehouse_id,
           ((p.id * 53 + w.id * 17) % 500) AS stock,
           ((p.id + w.id * 7) % 50) AS reserved
    FROM products p
    CROSS JOIN warehouses w
)
INSERT INTO inventory (product_id, warehouse_id, stock, reserved, update_date)
SELECT product_id, warehouse_id, stock, LEAST(stock, reserved), DATE '2026-11-30'
FROM base;

-- 12.1 回填商品维度的当前库存 = 该商品在所有仓库的快照库存合计
UPDATE products p
SET stock = s.qty
FROM (
    SELECT product_id, SUM(stock) AS qty
    FROM inventory
    GROUP BY product_id
) s
WHERE p.id = s.product_id;

-- 13. 退款：退款中/已退款订单各 1 张退款单，共 2000 条
INSERT INTO refunds (order_id, customer_id, refund_amount, reason, status, refund_date)
SELECT o.id,
       o.customer_id,
       o.pay_amount,
       (ARRAY['商品质量问题','物流损坏','七天无理由','与描述不符','发错货','不喜欢'])[1 + (o.id % 6)],
       CASE WHEN o.status = 7 THEN 2 ELSE 1 END,
       o.order_date + (3 + (o.id % 5))
FROM orders o
WHERE o.status IN (6, 7);

-- ============================================================
-- 索引（提升查询性能）
-- ============================================================
CREATE INDEX idx_orders_customer ON orders(customer_id);
CREATE INDEX idx_orders_date ON orders(order_date);
CREATE INDEX idx_orders_status ON orders(status);
CREATE INDEX idx_orders_region ON orders(region);
CREATE INDEX idx_orders_date_status ON orders(order_date, status);
CREATE INDEX idx_order_items_order ON order_items(order_id);
CREATE INDEX idx_order_items_product ON order_items(product_id);
CREATE INDEX idx_customers_region ON customers(region);
CREATE INDEX idx_customers_vip ON customers(vip_level);
CREATE INDEX idx_products_category ON products(category_id);
CREATE INDEX idx_products_status ON products(status);
CREATE INDEX idx_payments_order ON payments(order_id);
CREATE INDEX idx_payments_status ON payments(status);
CREATE INDEX idx_shipments_order ON shipments(order_id);
CREATE INDEX idx_reviews_product ON reviews(product_id);
CREATE INDEX idx_reviews_customer ON reviews(customer_id);
CREATE INDEX idx_inventory_product ON inventory(product_id);
CREATE INDEX idx_inventory_warehouse ON inventory(warehouse_id);
CREATE INDEX idx_refunds_order ON refunds(order_id);
CREATE INDEX idx_refunds_status ON refunds(status);

-- ============================================================
-- 导入即校验：任何一条不勾稽就直接回滚，避免“看起来成功、算出来是错数”
-- ============================================================
DO $$
DECLARE
    bad_orders INT;
    bad_payments INT;
    bad_dates INT;
    bad_stock INT;
BEGIN
    SELECT COUNT(*) INTO bad_orders
    FROM orders o
    LEFT JOIN (
        SELECT order_id, ROUND(SUM(amount)::numeric, 2) AS items_amount
        FROM order_items
        GROUP BY order_id
    ) s ON s.order_id = o.id
    WHERE s.items_amount IS NULL
       OR ABS(o.total_amount - s.items_amount) > 0.01
       OR ABS(o.pay_amount - (o.total_amount - o.discount_amount + o.freight)) > 0.01;

    SELECT COUNT(*) INTO bad_payments
    FROM orders o
    LEFT JOIN (
        SELECT order_id, ROUND(SUM(amount)::numeric, 2) AS paid_amount
        FROM payments
        WHERE status = 1
        GROUP BY order_id
    ) p ON p.order_id = o.id
    WHERE o.status IN (2, 3, 4, 6, 7)
      AND (p.paid_amount IS NULL OR ABS(p.paid_amount - o.pay_amount) > 0.01);

    SELECT COUNT(*) INTO bad_dates
    FROM orders
    WHERE order_date < DATE '2025-01-01' OR order_date > DATE '2026-11-30';

    SELECT COUNT(*) INTO bad_stock
    FROM products p
    LEFT JOIN (
        SELECT product_id, SUM(stock) AS qty
        FROM inventory
        GROUP BY product_id
    ) s ON s.product_id = p.id
    WHERE s.qty IS NULL OR p.stock <> s.qty;

    IF bad_orders > 0 THEN
        RAISE EXCEPTION '订单金额勾稽失败：% 条订单与明细/实付公式不一致', bad_orders;
    END IF;
    IF bad_payments > 0 THEN
        RAISE EXCEPTION '支付金额勾稽失败：% 条已付款订单没有等额成功支付记录', bad_payments;
    END IF;
    IF bad_dates > 0 THEN
        RAISE EXCEPTION '订单日期越界：% 条订单不在 2025-01-01 ~ 2026-11-30', bad_dates;
    END IF;
    IF bad_stock > 0 THEN
        RAISE EXCEPTION '商品库存勾稽失败：% 条商品的 stock 与仓库快照合计不一致', bad_stock;
    END IF;
END $$;

COMMIT;

ANALYZE;

-- ============================================================
-- 导入后核对（可单独执行）
-- ============================================================

-- 12.1 行数
-- SELECT 'categories' AS table_name, COUNT(*) AS rows FROM categories
-- UNION ALL SELECT 'products', COUNT(*) FROM products
-- UNION ALL SELECT 'customers', COUNT(*) FROM customers
-- UNION ALL SELECT 'warehouses', COUNT(*) FROM warehouses
-- UNION ALL SELECT 'suppliers', COUNT(*) FROM suppliers
-- UNION ALL SELECT 'orders', COUNT(*) FROM orders
-- UNION ALL SELECT 'order_items', COUNT(*) FROM order_items
-- UNION ALL SELECT 'payments', COUNT(*) FROM payments
-- UNION ALL SELECT 'shipments', COUNT(*) FROM shipments
-- UNION ALL SELECT 'reviews', COUNT(*) FROM reviews
-- UNION ALL SELECT 'inventory', COUNT(*) FROM inventory
-- UNION ALL SELECT 'refunds', COUNT(*) FROM refunds;

-- 12.2 订单日期范围与月度分布
-- SELECT MIN(order_date) AS first_day, MAX(order_date) AS last_day, COUNT(*) AS orders
-- FROM orders;
-- SELECT DATE_TRUNC('month', order_date)::date AS month,
--        COUNT(*) AS orders,
--        ROUND(SUM(pay_amount)::numeric, 2) AS pay_amount
-- FROM orders
-- GROUP BY 1 ORDER BY 1;

-- 12.3 金额勾稽（应返回 0 行）
-- SELECT o.id, o.total_amount,
--        ROUND(SUM(oi.amount)::numeric, 2) AS items_amount,
--        o.pay_amount,
--        ROUND((o.total_amount - o.discount_amount + o.freight)::numeric, 2) AS formula_amount
-- FROM orders o
-- JOIN order_items oi ON oi.order_id = o.id
-- GROUP BY o.id
-- HAVING ABS(o.total_amount - SUM(oi.amount)) > 0.01
--     OR ABS(o.pay_amount - (o.total_amount - o.discount_amount + o.freight)) > 0.01;

-- 12.4 状态分布（20000 单）
-- SELECT status, COUNT(*) AS orders,
--        ROUND(100.0 * COUNT(*) / SUM(COUNT(*)) OVER (), 2) AS pct
-- FROM orders
-- GROUP BY status ORDER BY status;

-- 12.5 核心口径基线（用于和平台问数结果对照）
-- SELECT
--     ROUND(SUM(total_amount)::numeric, 2) AS gmv,
--     ROUND(SUM(pay_amount) FILTER (WHERE status >= 2 AND status <> 5)::numeric, 2) AS paid_gmv,
--     COUNT(*) FILTER (WHERE status >= 2 AND status <> 5) AS paid_orders,
--     COUNT(*) FILTER (WHERE status = 4) AS completed_orders,
--     COUNT(*) FILTER (WHERE status = 5) AS cancelled_orders,
--     COUNT(*) FILTER (WHERE status = 7) AS refunded_orders,
--     COUNT(DISTINCT customer_id) AS buyers
-- FROM orders;
