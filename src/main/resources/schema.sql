CREATE TABLE IF NOT EXISTS accounts (
 id VARCHAR(50) PRIMARY KEY, email VARCHAR(180) UNIQUE, password_hash VARCHAR(120),
 city VARCHAR(40) NOT NULL, address VARCHAR(250) NOT NULL, lat DOUBLE PRECISION, lng DOUBLE PRECISION,
 diet VARCHAR(16) NOT NULL, allergens VARCHAR(250) NOT NULL, budget INT NOT NULL CHECK(budget BETWEEN 1 AND 100000),
 revision INT NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS sessions (
 digest CHAR(64) PRIMARY KEY, uid VARCHAR(50) NOT NULL, expires BIGINT NOT NULL,
 FOREIGN KEY(uid) REFERENCES accounts(id)
);
CREATE TABLE IF NOT EXISTS restaurants (
 id VARCHAR(10) PRIMARY KEY, name VARCHAR(100), city VARCHAR(40), cuisine VARCHAR(50),
 lat DOUBLE PRECISION, lng DOUBLE PRECISION, rating DOUBLE PRECISION, open_hours VARCHAR(30), is_open BOOLEAN, price_band INT
);
CREATE TABLE IF NOT EXISTS dishes (
 id VARCHAR(10) PRIMARY KEY, restaurant_id VARCHAR(10) NOT NULL,
 name VARCHAR(100), veg_type VARCHAR(10), jain_friendly BOOLEAN, spice_level INT,
 allergens VARCHAR(150), price INT, prep_minutes INT, rating DOUBLE PRECISION,
 FOREIGN KEY(restaurant_id) REFERENCES restaurants(id)
);
CREATE TABLE IF NOT EXISTS cart (
 uid VARCHAR(50) NOT NULL, dish_id VARCHAR(10) NOT NULL,
 qty INT NOT NULL CHECK(qty BETWEEN 1 AND 100), PRIMARY KEY(uid,dish_id),
 FOREIGN KEY(uid) REFERENCES accounts(id), FOREIGN KEY(dish_id) REFERENCES dishes(id)
);
CREATE TABLE IF NOT EXISTS previews (
 uid VARCHAR(50) PRIMARY KEY, nonce VARCHAR(60) NOT NULL UNIQUE, revision INT,
 expires BIGINT, phase INT, total INT, snapshot TEXT NOT NULL,
 FOREIGN KEY(uid) REFERENCES accounts(id)
);
CREATE TABLE IF NOT EXISTS orders (
 id VARCHAR(50) PRIMARY KEY, uid VARCHAR(50) NOT NULL,
 created BIGINT, status VARCHAR(30), total INT, address VARCHAR(300), snapshot TEXT NOT NULL,
 FOREIGN KEY(uid) REFERENCES accounts(id)
);

CREATE TABLE IF NOT EXISTS guests (
 uid VARCHAR(50) PRIMARY KEY, confirmed BOOLEAN NOT NULL DEFAULT FALSE,
 FOREIGN KEY(uid) REFERENCES accounts(id)
);
CREATE TABLE IF NOT EXISTS welcome_coupons (
 uid VARCHAR(50) PRIMARY KEY, FOREIGN KEY(uid) REFERENCES accounts(id)
);
CREATE TABLE IF NOT EXISTS order_discounts (
 order_id VARCHAR(50) PRIMARY KEY, amount INT NOT NULL,
 FOREIGN KEY(order_id) REFERENCES orders(id)
);

CREATE TABLE IF NOT EXISTS pending_food_preferences (
 uid VARCHAR(50) PRIMARY KEY, FOREIGN KEY(uid) REFERENCES accounts(id)
);

CREATE TABLE IF NOT EXISTS active_promotions (
 uid VARCHAR(50) PRIMARY KEY, code VARCHAR(20) NOT NULL,
 FOREIGN KEY(uid) REFERENCES accounts(id)
);
CREATE TABLE IF NOT EXISTS order_promotion_codes (
 order_id VARCHAR(50) PRIMARY KEY, code VARCHAR(20) NOT NULL,
 FOREIGN KEY(order_id) REFERENCES orders(id)
);
CREATE TABLE IF NOT EXISTS restaurant_favorites (
 uid VARCHAR(50) NOT NULL, restaurant_id VARCHAR(10) NOT NULL,
 PRIMARY KEY(uid,restaurant_id),
 FOREIGN KEY(uid) REFERENCES accounts(id), FOREIGN KEY(restaurant_id) REFERENCES restaurants(id)
);
CREATE TABLE IF NOT EXISTS restaurant_reviews (
 id VARCHAR(50) PRIMARY KEY, restaurant_id VARCHAR(10) NOT NULL, order_id VARCHAR(50) NOT NULL UNIQUE,
 rating INT NOT NULL CHECK(rating BETWEEN 1 AND 5), body VARCHAR(500) NOT NULL, created BIGINT NOT NULL,
 FOREIGN KEY(restaurant_id) REFERENCES restaurants(id), FOREIGN KEY(order_id) REFERENCES orders(id)
);
CREATE TABLE IF NOT EXISTS reservations (
 id VARCHAR(50) PRIMARY KEY, uid VARCHAR(50) NOT NULL, restaurant_id VARCHAR(10) NOT NULL,
 day_text VARCHAR(10) NOT NULL, slot_text VARCHAR(5) NOT NULL, party INT NOT NULL CHECK(party BETWEEN 1 AND 8),
 state VARCHAR(15) NOT NULL, created BIGINT NOT NULL,
 FOREIGN KEY(uid) REFERENCES accounts(id), FOREIGN KEY(restaurant_id) REFERENCES restaurants(id)
);

CREATE TABLE IF NOT EXISTS preference_memory (
 uid VARCHAR(50) PRIMARY KEY, FOREIGN KEY(uid) REFERENCES accounts(id)
);
