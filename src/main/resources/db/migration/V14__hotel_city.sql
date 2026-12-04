-- Many hotels are sold: customers search by destination (city). Nullable so existing hotels keep
-- working; until it is filled in, the destination search still matches the hotel name and address.
ALTER TABLE hotels ADD COLUMN city VARCHAR(100);
CREATE INDEX idx_hotels_city ON hotels(city);
