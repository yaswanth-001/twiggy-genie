CREATE TABLE IF NOT EXISTS accounts (
 id VARCHAR(50) PRIMARY KEY, email VARCHAR(180) UNIQUE, password_hash VARCHAR(120),
 city VARCHAR(40) NOT NULL, address VARCHAR(250) NOT NULL, lat DOUBLE, lng DOUBLE,
 diet VARCHAR(16) NOT NULL, allergens VARCHAR(250) NOT NULL, budget INT NOT NULL,
 revision INT DEFAULT 0, preferences TEXT
);
CREATE TABLE IF NOT EXISTS sessions (
 digest CHAR(64) PRIMARY KEY, uid VARCHAR(50) REFERENCES accounts(id), expires BIGINT NOT NULL
);
CREATE TABLE IF NOT EXISTS restaurants (
 id VARCHAR(10) PRIMARY KEY, name VARCHAR(100), city VARCHAR(40), cuisine VARCHAR(50),
 lat DOUBLE, lng DOUBLE, rating DOUBLE, open_hours VARCHAR(30), is_open BOOLEAN, price_band INT
);
CREATE TABLE IF NOT EXISTS dishes (
 id VARCHAR(10) PRIMARY KEY, restaurant_id VARCHAR(10) REFERENCES restaurants(id),
 name VARCHAR(100), veg_type VARCHAR(10), jain_friendly BOOLEAN, spice_level INT,
 allergens VARCHAR(150), price INT, prep_minutes INT, rating DOUBLE
);
CREATE TABLE IF NOT EXISTS cart (
 uid VARCHAR(50) REFERENCES accounts(id), dish_id VARCHAR(10) REFERENCES dishes(id),
 qty INT CHECK(qty BETWEEN 1 AND 100), PRIMARY KEY(uid,dish_id)
);
CREATE TABLE IF NOT EXISTS previews (
 uid VARCHAR(50) PRIMARY KEY REFERENCES accounts(id), nonce VARCHAR(60), revision INT,
 expires BIGINT, phase INT, total INT, snapshot TEXT
);
CREATE TABLE IF NOT EXISTS orders (
 id VARCHAR(50) PRIMARY KEY, uid VARCHAR(50) REFERENCES accounts(id),
 created BIGINT, status VARCHAR(30), total INT, address VARCHAR(300), snapshot TEXT
);
