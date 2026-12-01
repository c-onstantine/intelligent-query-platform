-- ============================================================
-- IQP 智能问数平台 — 测试数据库 SQL
-- 数据库类型：PostgreSQL 14+
-- 数据库名：iqp_demo
-- 场景：电商销售分析（多表关联 / 时间序列 / 分类维度 / 比率 / 表达式）
-- 用法：psql -U postgres -d iqp_demo -f iqp_demo_data.sql
--       或在 pgAdmin / DBeaver 中直接执行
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
    DATE '2024-01-01' + g.id,  -- 每天一单，覆盖约55个月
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
INSERT INTO order_items (order_id, product_id, quantity, unit_price, discount, amount)
SELECT
    o.id,
    1 + floor(random() * 200)::int,
    1 + floor(random() * 5)::int,
    (SELECT price FROM products WHERE id = 1 + floor(random() * 200)::int),
    CASE WHEN random() > 0.5 THEN ROUND((random() * 100)::numeric, 2) ELSE 0 END,
    ROUND(((SELECT price FROM products WHERE id = 1 + floor(random() * 200)::int) * (1 + floor(random() * 5)::int) - CASE WHEN random() > 0.5 THEN ROUND((random() * 100)::numeric, 2) ELSE 0 END))::numeric, 2)
FROM orders o
CROSS JOIN generate_series(1, CASE WHEN random() > 0.3 THEN 1 WHEN random() > 0.6 THEN 2 WHEN random() > 0.8 THEN 3 WHEN random() > 0.9 THEN 4 ELSE 5 END) AS g(item_seq)
WHERE o.id <= 20000;

-- 修正 order_items.amount = quantity * unit_price - discount（精确计算）
UPDATE order_items SET
    amount = quantity * unit_price - discount;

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

-- 10. 商品评价（已完成订单约1/3有评价，约10000条）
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

-- 11. 库存快照（200商品 × 10仓库 = 2000行，日期为2026-06-30）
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
