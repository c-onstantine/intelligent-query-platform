-- ============================================================
-- IQP 智能问数平台 — 测试数据库 SQL
-- 数据库类型：PostgreSQL 14+
-- 数据库名：iqp_demo
-- 场景：电商销售分析（多表关联 / 时间序列 / 分类维度 / 比率 / 表达式）
-- 用法：psql -U postgres -d iqp_demo -f iqp_demo_data.sql
--       或在 pgAdmin / DBeaver 中直接执行
-- 注释：所有表与字段均带 COMMENT 注释，术语（度量/维度/枚举字典）与
--       docs/2026-12-01-metric-config-guide.md 对齐，可直接据此配置语义模型与指标
-- ============================================================

-- 清理（如已存在则先删除）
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

-- 表与字段注释（度量/维度/枚举字典口径，对齐 docs/2026-12-01-metric-config-guide.md）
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
    status        SMALLINT NOT NULL DEFAULT 1,  -- 1=在售 0=下架
    create_date   DATE NOT NULL,
    update_date   DATE
);

COMMENT ON TABLE products IS '商品维度表，粒度：一行一个商品。作为维度：品牌、分类、商品状态；可配置度量：平均售价=AVG(price)、库存量=SUM(stock)';
COMMENT ON COLUMN products.id IS '商品ID，主键';
COMMENT ON COLUMN products.name IS '商品名称，形如 商品-1';
COMMENT ON COLUMN products.category_id IS '所属分类ID，关联 categories.id';
COMMENT ON COLUMN products.brand IS '品牌名称，如 华为、小米';
COMMENT ON COLUMN products.price IS '商品售价（元）';
COMMENT ON COLUMN products.cost IS '商品成本价（元），用于毛利测算';
COMMENT ON COLUMN products.stock IS '当前库存数量（件）';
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
    gender        SMALLINT NOT NULL,  -- 1=男 2=女
    age           INTEGER,
    region        VARCHAR(20) NOT NULL,
    city          VARCHAR(50) NOT NULL,
    phone         VARCHAR(20),
    email         VARCHAR(100),
    register_date DATE NOT NULL,
    vip_level     SMALLINT DEFAULT 0,  -- 0=普通 1=银卡 2=金卡 3=钻石
    member_points INTEGER DEFAULT 0,
    status        SMALLINT NOT NULL DEFAULT 1  -- 1=正常 0=冻结
);

COMMENT ON TABLE customers IS '客户维度表，粒度：一行一个客户。作为维度：性别、年龄段、大区、城市、会员等级、注册日期；可配置度量：客户数=COUNT(id)';
COMMENT ON COLUMN customers.id IS '客户ID，主键';
COMMENT ON COLUMN customers.name IS '客户姓名';
COMMENT ON COLUMN customers.gender IS '性别：1=男 2=女';
COMMENT ON COLUMN customers.age IS '年龄（岁）';
COMMENT ON COLUMN customers.region IS '所属大区：华东/华北/华南/西南/华中/西北/东北';
COMMENT ON COLUMN customers.city IS '所在城市';
COMMENT ON COLUMN customers.phone IS '联系电话';
COMMENT ON COLUMN customers.email IS '电子邮箱';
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
    cooperation_level SMALLINT DEFAULT 1  -- 1=普通 2=核心 3=战略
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
    total_amount    NUMERIC(12,2) NOT NULL,   -- 商品总金额
    discount_amount NUMERIC(12,2) DEFAULT 0,  -- 优惠金额
    pay_amount      NUMERIC(12,2) NOT NULL,  -- 实付金额
    freight         NUMERIC(10,2) DEFAULT 0, -- 运费
    status          SMALLINT NOT NULL,  -- 1=待付款 2=已付款 3=已发货 4=已完成 5=已取消 6=退款中 7=已退款
    payment_method  VARCHAR(20),  -- alipay/wechat/credit_card/bank_transfer
    channel         VARCHAR(20),  -- app/web/mini_program/third_party
    region          VARCHAR(20),  -- 下单地区
    remark          TEXT
);

COMMENT ON TABLE orders IS '订单事实表，粒度：一行一个订单。核心度量：GMV=SUM(total_amount)、实付金额=SUM(pay_amount)、订单数=COUNT(id)、客单价=AVG(pay_amount)；核心维度：下单日期、订单状态、下单渠道、支付方式、大区';
COMMENT ON COLUMN orders.id IS '订单ID，主键，可作为 COUNT 度量的统计列';
COMMENT ON COLUMN orders.order_no IS '订单编号，形如 ORD0000000001，唯一';
COMMENT ON COLUMN orders.customer_id IS '下单客户ID，关联 customers.id';
COMMENT ON COLUMN orders.order_date IS '下单日期，时间维度，用于趋势、同比环比分析';
COMMENT ON COLUMN orders.total_amount IS '商品总金额（元），优惠前金额，GMV 度量的统计列';
COMMENT ON COLUMN orders.discount_amount IS '订单级优惠金额（元）';
COMMENT ON COLUMN orders.pay_amount IS '实付金额（元）= 商品总金额 - 优惠金额 + 运费，销售额度量的统计列';
COMMENT ON COLUMN orders.freight IS '运费（元）';
COMMENT ON COLUMN orders.status IS '订单状态：1=待付款 2=已付款 3=已发货 4=已完成 5=已取消 6=退款中 7=已退款；口径示例：退款GMV = status=7 的 SUM(pay_amount)';
COMMENT ON COLUMN orders.payment_method IS '支付方式：alipay=支付宝 wechat=微信 credit_card=信用卡 bank_transfer=银行转账';
COMMENT ON COLUMN orders.channel IS '下单渠道：app=App web=网页 mini_program=小程序 third_party=第三方';
COMMENT ON COLUMN orders.region IS '下单地区（大区），地区维度的分组列';
COMMENT ON COLUMN orders.remark IS '订单备注：加急发货/开发票，无备注为 NULL';

-- ============================================================
-- 7. 订单明细表（order_items）
-- ============================================================
CREATE TABLE order_items (
    id          SERIAL PRIMARY KEY,
    order_id    INTEGER NOT NULL REFERENCES orders(id),
    product_id  INTEGER NOT NULL REFERENCES products(id),
    quantity    INTEGER NOT NULL,
    unit_price  NUMERIC(10,2) NOT NULL,  -- 成交单价
    discount    NUMERIC(10,2) DEFAULT 0, -- 单品优惠
    amount      NUMERIC(12,2) NOT NULL   -- 小计 = quantity * unit_price - discount
);

COMMENT ON TABLE order_items IS '订单明细事实表，粒度：一行一个订单行（单个订单含 1-5 个商品）。核心度量：销量=SUM(quantity)、销售额=SUM(amount)；核心维度：商品、所属订单';
COMMENT ON COLUMN order_items.id IS '明细ID，主键';
COMMENT ON COLUMN order_items.order_id IS '所属订单ID，关联 orders.id';
COMMENT ON COLUMN order_items.product_id IS '商品ID，关联 products.id，商品维度的关联键';
COMMENT ON COLUMN order_items.quantity IS '购买数量（件），销量度量的统计列';
COMMENT ON COLUMN order_items.unit_price IS '成交单价（元），取自 products.price';
COMMENT ON COLUMN order_items.discount IS '单品优惠金额（元），不超过该行金额的 20%';
COMMENT ON COLUMN order_items.amount IS '行小计金额（元）= 购买数量 × 成交单价 - 单品优惠，销售额度量的统计列';

-- ============================================================
-- 8. 支付记录表（payments）
-- ============================================================
CREATE TABLE payments (
    id            SERIAL PRIMARY KEY,
    order_id      INTEGER NOT NULL REFERENCES orders(id),
    payment_method VARCHAR(20) NOT NULL,
    amount        NUMERIC(12,2) NOT NULL,
    status        SMALLINT NOT NULL,  -- 1=成功 0=失败
    payment_time  TIMESTAMP NOT NULL
);

COMMENT ON TABLE payments IS '支付流水事实表，粒度：一行一次支付。核心度量：支付金额=SUM(amount)、支付笔数=COUNT(id)；核心维度：支付方式、支付日期';
COMMENT ON COLUMN payments.id IS '支付流水ID，主键';
COMMENT ON COLUMN payments.order_id IS '关联订单ID，关联 orders.id';
COMMENT ON COLUMN payments.payment_method IS '支付方式：alipay/wechat/credit_card/bank_transfer';
COMMENT ON COLUMN payments.amount IS '支付金额（元），等于订单实付金额';
COMMENT ON COLUMN payments.status IS '支付结果：1=成功 0=失败';
COMMENT ON COLUMN payments.payment_time IS '支付时间，精确到日';

-- ============================================================
-- 9. 物流发货表（shipments）
-- ============================================================
CREATE TABLE shipments (
    id           SERIAL PRIMARY KEY,
    order_id     INTEGER NOT NULL REFERENCES orders(id),
    ship_date    DATE NOT NULL,
    receive_date DATE,
    carrier      VARCHAR(30),  -- 顺丰/中通/圆通/韵达/京东
    region       VARCHAR(20),
    status       SMALLINT NOT NULL  -- 1=已发货 2=运输中 3=已签收 4=异常
);

COMMENT ON TABLE shipments IS '物流发货事实表，粒度：一行一次发货。核心度量：发货单数=COUNT(id)、平均签收时长=AVG(receive_date - ship_date)；核心维度：承运商、收货大区、发货日期';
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
    rating      SMALLINT NOT NULL,  -- 1-5
    content     TEXT,
    review_date DATE NOT NULL
);

COMMENT ON TABLE reviews IS '商品评价事实表，粒度：一行一条评价。核心度量：评价数=COUNT(id)、平均评分=AVG(rating)、好评率=rating>=4 的评价占比；核心维度：商品、评分、评价日期';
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
    reserved    INTEGER DEFAULT 0,  -- 预留库存
    update_date DATE NOT NULL
);

COMMENT ON TABLE inventory IS '库存快照事实表，粒度：一行一个商品在一个仓库的某日快照。核心度量：库存量=SUM(stock)、可用库存=SUM(stock - reserved)；核心维度：商品、仓库、快照日期';
COMMENT ON COLUMN inventory.id IS '快照ID，主键';
COMMENT ON COLUMN inventory.product_id IS '商品ID，关联 products.id';
COMMENT ON COLUMN inventory.warehouse_id IS '仓库ID，关联 warehouses.id';
COMMENT ON COLUMN inventory.stock IS '库存数量（件），库存量度量的统计列';
COMMENT ON COLUMN inventory.reserved IS '预留（占用）库存数量（件）';
COMMENT ON COLUMN inventory.update_date IS '库存快照日期，当前固定为 2026-06-30';

-- ============================================================
-- 12. 退款记录表（refunds）
-- ============================================================
CREATE TABLE refunds (
    id            SERIAL PRIMARY KEY,
    order_id      INTEGER NOT NULL REFERENCES orders(id),
    customer_id   INTEGER NOT NULL REFERENCES customers(id),
    refund_amount NUMERIC(12,2) NOT NULL,
    reason        VARCHAR(200),
    status        SMALLINT NOT NULL,  -- 1=申请中 2=已退款 3=已拒绝
    refund_date   DATE NOT NULL
);

COMMENT ON TABLE refunds IS '退款事实表，粒度：一行一张退款单。核心度量：退款金额=SUM(refund_amount)、退款单数=COUNT(id)；核心维度：退款状态、退款原因、退款日期';
COMMENT ON COLUMN refunds.id IS '退款单ID，主键';
COMMENT ON COLUMN refunds.order_id IS '关联订单ID，关联 orders.id';
COMMENT ON COLUMN refunds.customer_id IS '申请退款客户ID，关联 customers.id';
COMMENT ON COLUMN refunds.refund_amount IS '退款金额（元），等于订单实付金额，退款金额度量的统计列';
COMMENT ON COLUMN refunds.reason IS '退款原因：商品质量问题/物流损坏/七天无理由/与描述不符/发错货/不喜欢';
COMMENT ON COLUMN refunds.status IS '退款状态：1=申请中 2=已退款 3=已拒绝';
COMMENT ON COLUMN refunds.refund_date IS '退款日期';

-- ============================================================
-- 数据生成
-- ============================================================

-- 1. 商品分类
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

-- 2. 商品（200个）
INSERT INTO products (name, category_id, brand, price, cost, stock, unit, status, create_date, update_date)
SELECT
    '商品-' || g.id,
    (g.id % 29) + 1,
    (ARRAY['华为','小米','苹果','联想','戴尔','海尔','美的','格力','耐克','阿迪达斯','欧莱雅','雅诗兰黛','三只松鼠','良品铺子','罗技','索尼','松下','飞利浦','安踏','李宁'])[1 + (g.id % 20)],
    ROUND((50 + random() * 4950)::numeric, 2),
    ROUND((20 + random() * 2000)::numeric, 2),
    (50 + floor(random() * 5000))::int,
    '件',
    CASE WHEN random() > 0.1 THEN 1 ELSE 0 END,
    DATE '2024-01-01' + (g.id % 365),
    DATE '2026-06-01' + (g.id % 180)
FROM generate_series(1, 200) AS g(id);

-- 3. 仓库（10个）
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

-- 4. 供应商（50个）
INSERT INTO suppliers (name, contact, phone, region, city, category, cooperation_level)
SELECT
    '供应商-' || g.id,
    (ARRAY['张','李','王','刘','陈','杨','赵','黄','周','吴','徐','孙','胡','朱','高','林','何','郭','马','罗'])[1 + (g.id % 20)] || '经理',
    '1' || lpad(floor(10000000000 + random() * 89999999999)::text, 11, '0'),
    (ARRAY['华东','华北','华南','西南','华中','西北','东北'])[1 + (g.id % 7)],
    (ARRAY['上海','北京','广州','深圳','成都','武汉','西安','杭州','南京','青岛'])[1 + (g.id % 10)],
    (ARRAY['数码电子','家用电器','服饰鞋包','美妆护肤','食品生鲜','家居家装','运动户外','图书文娱'])[1 + (g.id % 8)],
    CASE WHEN random() > 0.7 THEN 3 WHEN random() > 0.4 THEN 2 ELSE 1 END
FROM generate_series(1, 50) AS g(id);

-- 5. 客户（5000个）
INSERT INTO customers (name, gender, age, region, city, phone, email, register_date, vip_level, member_points, status)
SELECT
    (ARRAY['张','李','王','刘','陈','杨','赵','黄','周','吴','徐','孙','胡','朱','高','林','何','郭','马','罗','梁','宋','唐','许','韩','冯','邓','曹','曾','彭'])[1 + (g.id % 30)]
    || (ARRAY['伟','芳','娜','秀英','敏','静','丽','强','磊','军','洋','勇','艳','杰','娟','涛','明','超','秀兰','霞','平','刚','桂英'])[1 + (g.id % 23)],
    (CASE WHEN random() > 0.45 THEN 1 ELSE 2 END)::smallint,
    (18 + floor(random() * 50))::int,
    (ARRAY['华东','华北','华南','西南','华中','西北','东北'])[1 + (g.id % 7)],
    (ARRAY['上海','北京','广州','深圳','成都','武汉','西安','杭州','南京','青岛','长沙','重庆','苏州','天津','郑州','合肥','福州','厦门','宁波','大连'])[1 + (g.id % 20)],
    '1' || lpad(floor(10000000000 + random() * 89999999999)::text, 11, '0'),
    'user' || g.id || '@example.com',
    DATE '2023-01-01' + (g.id % 1000),
    CASE WHEN random() > 0.85 THEN 3 WHEN random() > 0.6 THEN 2 WHEN random() > 0.3 THEN 1 ELSE 0 END,
    (floor(random() * 10000))::int,
    CASE WHEN random() > 0.05 THEN 1 ELSE 0 END
FROM generate_series(1, 5000) AS g(id);

-- 6. 订单（20000单，跨越2024-2026两年）
INSERT INTO orders (order_no, customer_id, order_date, total_amount, discount_amount, pay_amount, freight, status, payment_method, channel, region, remark)
SELECT
    'ORD' || lpad(g.id::text, 10, '0'),
    1 + floor(random() * 5000)::int,
    DATE '2024-01-01' + (g.id % 900),  -- 平均每天约22单，覆盖 2024-01 至 2026-06 共30个月
    ROUND((50 + random() * 9950)::numeric, 2),
    CASE WHEN random() > 0.3 THEN ROUND((random() * 500)::numeric, 2) ELSE 0 END,
    ROUND(((50 + random() * 9950) - CASE WHEN random() > 0.3 THEN ROUND((random() * 500)::numeric, 2) ELSE 0 END + (CASE WHEN random() > 0.2 THEN 10 ELSE 0 END))::numeric, 2),
    CASE WHEN random() > 0.2 THEN 10 ELSE 0 END,
    CASE
        WHEN random() > 0.85 THEN 7  -- 已退款
        WHEN random() > 0.75 THEN 6  -- 退款中
        WHEN random() > 0.65 THEN 5  -- 已取消
        WHEN random() > 0.25 THEN 4  -- 已完成
        WHEN random() > 0.10 THEN 3  -- 已发货
        WHEN random() > 0.03 THEN 2  -- 已付款
        ELSE 1                       -- 待付款
    END::smallint,
    (ARRAY['alipay','wechat','credit_card','bank_transfer'])[1 + floor(random() * 4)::int],
    (ARRAY['app','web','mini_program','third_party'])[1 + floor(random() * 4)::int],
    (ARRAY['华东','华北','华南','西南','华中','西北','东北'])[1 + floor(random() * 7)::int],
    CASE WHEN random() > 0.9 THEN '加急发货' WHEN random() > 0.8 THEN '开发票' ELSE NULL END
FROM generate_series(1, 20000) AS g(id);

-- 7. 订单明细（每单1-5个商品，约60000行）
WITH items AS (
    SELECT o.id AS order_id,
           generate_series(1, 1 + floor(random() * 5)::int) AS seq
    FROM orders o
    WHERE o.id <= 20000
), picked AS (
    SELECT i.order_id,
           1 + floor(random() * 200)::int AS product_id,
           1 + floor(random() * 5)::int   AS quantity
    FROM items i
), priced AS (
    SELECT k.order_id,
           k.product_id,
           k.quantity,
           p.price,
           -- 单品优惠不超过该行金额的 20%，保证 amount 非负
           CASE WHEN random() > 0.5
                THEN ROUND((p.price * k.quantity * random() * 0.2)::numeric, 2)
                ELSE 0 END AS discount
    FROM picked k
    JOIN products p ON p.id = k.product_id
)
INSERT INTO order_items (order_id, product_id, quantity, unit_price, discount, amount)
SELECT order_id,
       product_id,
       quantity,
       price,
       discount,
       ROUND((price * quantity - discount)::numeric, 2)
FROM priced;

-- 8. 支付记录（已付款及之后的订单有支付记录）
INSERT INTO payments (order_id, payment_method, amount, status, payment_time)
SELECT
    o.id,
    o.payment_method,
    o.pay_amount,
    CASE WHEN o.status >= 2 THEN 1 ELSE 0 END,
    o.order_date + (floor(random() * 3)::int)
FROM orders o
WHERE o.status >= 2;

-- 9. 物流发货（已发货及之后的订单有发货记录）
INSERT INTO shipments (order_id, ship_date, receive_date, carrier, region, status)
SELECT
    o.id,
    o.order_date + (1 + floor(random() * 3)::int),
    CASE WHEN o.status >= 4 THEN o.order_date + (3 + floor(random() * 7)::int) ELSE NULL END,
    (ARRAY['顺丰','中通','圆通','韵达','京东'])[1 + floor(random() * 5)::int],
    o.region,
    CASE
        WHEN o.status = 7 THEN 4  -- 异常
        WHEN o.status >= 4 THEN 3  -- 已签收
        WHEN o.status >= 3 THEN 2  -- 运输中
        ELSE 1  -- 已发货
    END
FROM orders o
WHERE o.status >= 3;

-- 10. 商品评价（已完成订单中约四成有评价）
INSERT INTO reviews (product_id, customer_id, order_id, rating, content, review_date)
SELECT
    (SELECT oi.product_id FROM order_items oi WHERE oi.order_id = o.id ORDER BY random() LIMIT 1),
    o.customer_id,
    o.id,
    (CASE WHEN random() > 0.7 THEN 5 WHEN random() > 0.4 THEN 4 WHEN random() > 0.2 THEN 3 WHEN random() > 0.05 THEN 2 ELSE 1 END)::smallint,
    (ARRAY['质量很好，物流很快！','性价比不错，会回购','包装很好，产品满意','一般般，还行','有点小瑕疵但整体可以','非常推荐给大家','第二次购买了，品质稳定','发货有点慢但东西不错','价格实惠质量过关','客服态度好解决问题快'])[1 + floor(random() * 10)::int],
    o.order_date + (1 + floor(random() * 7)::int)
FROM orders o
WHERE o.status = 4 AND random() > 0.6
LIMIT 10000;

-- 11. 库存快照（在售商品 × 10仓库，快照日期 2026-06-30）
INSERT INTO inventory (product_id, warehouse_id, stock, reserved, update_date)
SELECT
    p.id,
    w.id,
    (floor(random() * 500))::int,
    (floor(random() * 50))::int,
    DATE '2026-06-30'
FROM products p
CROSS JOIN warehouses w
WHERE p.status = 1;

-- 12. 退款记录（已退款和退款中的订单有退款记录）
INSERT INTO refunds (order_id, customer_id, refund_amount, reason, status, refund_date)
SELECT
    o.id,
    o.customer_id,
    o.pay_amount,
    (ARRAY['商品质量问题','物流损坏','七天无理由','与描述不符','发错货','不喜欢'])[1 + floor(random() * 6)::int],
    CASE WHEN o.status = 7 THEN 2 ELSE 1 END,
    o.order_date + (3 + floor(random() * 5)::int)
FROM orders o
WHERE o.status IN (6, 7);

-- ============================================================
-- 索引（提升查询性能）
-- ============================================================
CREATE INDEX idx_orders_customer ON orders(customer_id);
CREATE INDEX idx_orders_date ON orders(order_date);
CREATE INDEX idx_orders_status ON orders(status);
CREATE INDEX idx_orders_region ON orders(region);
CREATE INDEX idx_order_items_order ON order_items(order_id);
CREATE INDEX idx_order_items_product ON order_items(product_id);
CREATE INDEX idx_customers_region ON customers(region);
CREATE INDEX idx_customers_vip ON customers(vip_level);
CREATE INDEX idx_products_category ON products(category_id);
CREATE INDEX idx_products_status ON products(status);
CREATE INDEX idx_payments_order ON payments(order_id);
CREATE INDEX idx_shipments_order ON shipments(order_id);
CREATE INDEX idx_reviews_product ON reviews(product_id);
CREATE INDEX idx_reviews_customer ON reviews(customer_id);
CREATE INDEX idx_inventory_product ON inventory(product_id);
CREATE INDEX idx_inventory_warehouse ON inventory(warehouse_id);
CREATE INDEX idx_refunds_order ON refunds(order_id);

-- ============================================================
-- 数据统计（导入后执行可验证数据量）
-- ============================================================
-- \echo '=== 数据量验证 ==='
-- SELECT 'customers' AS table_name, count(*) FROM customers
-- UNION ALL SELECT 'products', count(*) FROM products
-- UNION ALL SELECT 'orders', count(*) FROM orders
-- UNION ALL SELECT 'order_items', count(*) FROM order_items
-- UNION ALL SELECT 'payments', count(*) FROM payments
-- UNION ALL SELECT 'shipments', count(*) FROM shipments
-- UNION ALL SELECT 'reviews', count(*) FROM reviews
-- UNION ALL SELECT 'inventory', count(*) FROM inventory
-- UNION ALL SELECT 'refunds', count(*) FROM refunds
-- UNION ALL SELECT 'categories', count(*) FROM categories
-- UNION ALL SELECT 'warehouses', count(*) FROM warehouses
-- UNION ALL SELECT 'suppliers', count(*) FROM suppliers;
