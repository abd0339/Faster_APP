-- Combination offers: these items together, each in this number.
CREATE TABLE offer_combo_items (
    offer_id bigint NOT NULL,
    item_id bigint NOT NULL,
    quantity integer NOT NULL,
    PRIMARY KEY (offer_id, item_id),
    CONSTRAINT fk_combo_offer FOREIGN KEY (offer_id) REFERENCES offers (id) ON DELETE CASCADE,
    CONSTRAINT fk_combo_item FOREIGN KEY (item_id) REFERENCES items (id),
    CONSTRAINT combo_quantity_check CHECK (quantity >= 1)
);
CREATE INDEX idx_combo_item ON offer_combo_items (item_id);

-- What customers see on the page of a store.
ALTER TABLE users ADD COLUMN store_cover_url varchar(255);
ALTER TABLE users ADD COLUMN store_description varchar(300);

-- Reviews that everybody can read, and who reported them.
ALTER TABLE order_feedback ADD COLUMN store_review varchar(500);
ALTER TABLE order_feedback ADD COLUMN review_hidden boolean NOT NULL DEFAULT false;
CREATE TABLE review_reports (
    feedback_id bigint NOT NULL,
    user_id bigint NOT NULL,
    created_at timestamp(6) NOT NULL DEFAULT now(),
    PRIMARY KEY (feedback_id, user_id),
    CONSTRAINT fk_report_feedback FOREIGN KEY (feedback_id) REFERENCES order_feedback (id) ON DELETE CASCADE
);

-- Search. One spelling for words that people write in several ways: capital
-- letters, accents, and the Arabic letters and marks that are often left out.
CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public;
CREATE OR REPLACE FUNCTION public.search_text(value text) RETURNS text
    LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE
AS $$
    SELECT pg_catalog.translate(
        pg_catalog.regexp_replace(pg_catalog.lower(value), '[ًٌٍَُِّْـ]', '', 'g'),
        'àâäáãéèêëíìîïóòôöõúùûüçñأإآٱىةؤئ',
        'aaaaaeeeeiiiiooooouuuucnاااايهوي')
$$;
-- Kept by the database itself, so a search does not work them out again.
ALTER TABLE items ADD COLUMN search_name text GENERATED ALWAYS AS (public.search_text(name)) STORED;
ALTER TABLE categories ADD COLUMN search_name text GENERATED ALWAYS AS (public.search_text(name)) STORED;
CREATE INDEX idx_item_search ON items USING gin (search_name public.gin_trgm_ops);
