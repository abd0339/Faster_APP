-- Every table as it was in December 2026 (infra/migrations 0001-0014 included).
-- Runs only on an empty database. A database that already had its tables is
-- marked as version 1 without running this file.
-- Never change this file: add V2__short_name.sql next to it instead.

CREATE TABLE categories (
    id bigint NOT NULL,
    created_at timestamp(6) without time zone,
    display_order integer,
    icon character varying(255),
    is_active boolean,
    name character varying(255) NOT NULL,
    updated_at timestamp(6) without time zone,
    merchant_id bigint NOT NULL
);

CREATE SEQUENCE categories_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE categories_id_seq OWNED BY categories.id;

CREATE TABLE device_tokens (
    id bigint NOT NULL,
    created_at timestamp(6) without time zone,
    fcm_token character varying(512) NOT NULL,
    platform character varying(255) NOT NULL,
    updated_at timestamp(6) without time zone,
    user_id bigint NOT NULL
);

CREATE SEQUENCE device_tokens_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE device_tokens_id_seq OWNED BY device_tokens.id;

CREATE TABLE exchange_rate (
    id bigint NOT NULL,
    updated_at timestamp(6) without time zone,
    updated_by_admin_id bigint,
    usd_to_lbp_rate numeric(38,2) NOT NULL
);

CREATE TABLE item_addons (
    id bigint NOT NULL,
    extra_price numeric(10,2),
    is_available boolean,
    name character varying(255) NOT NULL,
    item_id bigint NOT NULL
);

CREATE SEQUENCE item_addons_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE item_addons_id_seq OWNED BY item_addons.id;

CREATE TABLE item_modifier_groups (
    id bigint NOT NULL,
    is_required boolean,
    max_selections integer,
    min_selections integer,
    name character varying(255) NOT NULL,
    item_id bigint NOT NULL
);

CREATE SEQUENCE item_modifier_groups_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE item_modifier_groups_id_seq OWNED BY item_modifier_groups.id;

CREATE TABLE items (
    id bigint NOT NULL,
    created_at timestamp(6) without time zone,
    description text,
    display_order integer,
    image_url character varying(255),
    is_available boolean,
    is_snoozed boolean,
    name character varying(255) NOT NULL,
    prep_time_minutes integer,
    price numeric(10,2) NOT NULL,
    service_fee numeric(10,2),
    snooze_until timestamp(6) without time zone,
    stock_quantity integer,
    tax_rate numeric(5,4),
    updated_at timestamp(6) without time zone,
    category_id bigint NOT NULL,
    merchant_id bigint NOT NULL
);

CREATE SEQUENCE items_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE items_id_seq OWNED BY items.id;

CREATE TABLE ledger_entries (
    id bigint NOT NULL,
    amount numeric(10,2) NOT NULL,
    balance_after numeric(10,2) NOT NULL,
    category character varying(255) NOT NULL,
    created_at timestamp(6) without time zone NOT NULL,
    delivery_fee numeric(10,2),
    description character varying(255) NOT NULL,
    payment_reference character varying(255),
    processed_by bigint,
    type character varying(255) NOT NULL,
    order_id bigint,
    user_id bigint NOT NULL,
    CONSTRAINT ledger_entries_category_check CHECK (((category)::text = ANY ((ARRAY['DRIVER_COMMISSION'::character varying, 'DRIVER_SETTLEMENT'::character varying, 'MERCHANT_COMMISSION'::character varying, 'MERCHANT_SETTLEMENT'::character varying, 'ADJUSTMENT'::character varying, 'REFUND'::character varying])::text[]))),
    CONSTRAINT ledger_entries_type_check CHECK (((type)::text = ANY ((ARRAY['DEBIT'::character varying, 'CREDIT'::character varying])::text[])))
);

CREATE SEQUENCE ledger_entries_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE ledger_entries_id_seq OWNED BY ledger_entries.id;

CREATE TABLE message_logs (
    id bigint NOT NULL,
    channel character varying(255) NOT NULL,
    created_at timestamp(6) without time zone,
    delivered_at timestamp(6) without time zone,
    error_message text,
    message_body text NOT NULL,
    message_type character varying(255) NOT NULL,
    provider character varying(255) NOT NULL,
    provider_message_id character varying(255),
    recipient_phone character varying(255) NOT NULL,
    related_order_id bigint,
    status character varying(255) NOT NULL,
    tracking_code character varying(255),
    CONSTRAINT message_logs_message_type_check CHECK (((message_type)::text = ANY ((ARRAY['O2O_TRACKING_LINK'::character varying, 'O2O_DRIVER_ASSIGNED'::character varying, 'DRIVER_DEBT_NOTIFICATION'::character varying, 'PLATFORM_ANNOUNCEMENT'::character varying, 'OTP_VERIFICATION'::character varying])::text[]))),
    CONSTRAINT message_logs_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'SENT'::character varying, 'DELIVERED'::character varying, 'FAILED'::character varying])::text[])))
);

CREATE SEQUENCE message_logs_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE message_logs_id_seq OWNED BY message_logs.id;

CREATE TABLE modifier_options (
    id bigint NOT NULL,
    extra_price numeric(10,2),
    is_available boolean,
    name character varying(255) NOT NULL,
    group_id bigint NOT NULL
);

CREATE SEQUENCE modifier_options_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE modifier_options_id_seq OWNED BY modifier_options.id;

CREATE TABLE offer_categories (
    offer_id bigint NOT NULL,
    category_id bigint NOT NULL
);

CREATE TABLE offer_items (
    offer_id bigint NOT NULL,
    item_id bigint NOT NULL
);

CREATE TABLE offers (
    id bigint NOT NULL,
    created_at timestamp(6) without time zone,
    description text,
    discount_percent numeric(5,2),
    end_date timestamp(6) without time zone,
    image_url character varying(255),
    is_active boolean,
    offer_type character varying(255),
    start_date timestamp(6) without time zone,
    title character varying(255) NOT NULL,
    updated_at timestamp(6) without time zone,
    usage_count integer,
    usage_limit integer,
    merchant_id bigint NOT NULL,
    CONSTRAINT offers_offer_type_check CHECK (((offer_type)::text = ANY ((ARRAY['PERCENTAGE'::character varying, 'FIXED_AMOUNT'::character varying, 'BUY_X_GET_Y'::character varying, 'FREE_DELIVERY'::character varying])::text[])))
);

CREATE SEQUENCE offers_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE offers_id_seq OWNED BY offers.id;

CREATE TABLE order_feedback (
    id bigint NOT NULL,
    created_at timestamp(6) without time zone,
    customer_id bigint NOT NULL,
    driver_id bigint,
    driver_stars integer,
    driver_thumbs_up boolean,
    merchant_id bigint,
    merchant_stars integer,
    negative_note text,
    order_id bigint NOT NULL,
    resolved boolean NOT NULL,
    resolved_at timestamp(6) without time zone,
    resolved_by_admin_id bigint
);

CREATE SEQUENCE order_feedback_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE order_feedback_id_seq OWNED BY order_feedback.id;

CREATE TABLE order_item_lines (
    id bigint NOT NULL,
    created_at timestamp(6) without time zone,
    item_id bigint NOT NULL,
    item_name character varying(255),
    order_id bigint NOT NULL,
    quantity integer NOT NULL
);

CREATE SEQUENCE order_item_lines_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE order_item_lines_id_seq OWNED BY order_item_lines.id;

CREATE TABLE orders (
    id bigint NOT NULL,
    accepted_at timestamp(6) without time zone,
    applied_offer_id bigint,
    cancel_reason character varying(255),
    commission_amount numeric(10,2),
    created_at timestamp(6) without time zone,
    customer_notes text,
    delivered_at timestamp(6) without time zone,
    delivery_address character varying(255),
    delivery_fee numeric(10,2),
    delivery_lat double precision,
    delivery_lng double precision,
    dispute_reason text,
    distance_flag_reason character varying(255),
    driver_pays_merchant numeric(10,2),
    estimated_prep_minutes integer,
    grand_total numeric(10,2),
    hidden_by_customer boolean NOT NULL,
    hidden_by_merchant boolean NOT NULL,
    is_distance_flagged boolean,
    is_price_flagged boolean,
    merchant_commission numeric(10,2),
    merchant_commission_billed boolean,
    offline_customer_landmark character varying(255),
    offline_customer_phone character varying(255),
    order_type character varying(255) NOT NULL,
    picked_up_at timestamp(6) without time zone,
    pickup_address character varying(255),
    pickup_lat double precision,
    pickup_lng double precision,
    price_flag_reason character varying(255),
    ride_vehicle character varying(20),
    status character varying(255) NOT NULL,
    total_price numeric(10,2) NOT NULL,
    tracking_code character varying(255) NOT NULL,
    updated_at timestamp(6) without time zone,
    customer_id bigint,
    driver_id bigint,
    merchant_id bigint,
    CONSTRAINT orders_order_type_check CHECK (((order_type)::text = ANY ((ARRAY['LOGISTICS'::character varying, 'MOBILITY'::character varying])::text[]))),
    CONSTRAINT orders_ride_vehicle_check CHECK (((ride_vehicle)::text = ANY ((ARRAY['MOTO'::character varying, 'CAR'::character varying, 'TOKTOK'::character varying])::text[]))),
    CONSTRAINT orders_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'ACCEPTED'::character varying, 'PREPARING'::character varying, 'READY_FOR_PICKUP'::character varying, 'PICKED_UP'::character varying, 'DELIVERED'::character varying, 'CANCELLED'::character varying, 'DISPUTED'::character varying])::text[])))
);

CREATE SEQUENCE orders_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE orders_id_seq OWNED BY orders.id;

CREATE TABLE otp_verifications (
    id bigint NOT NULL,
    attempts integer NOT NULL,
    channel character varying(10),
    code character varying(6) NOT NULL,
    created_at timestamp(6) without time zone,
    expires_at timestamp(6) without time zone NOT NULL,
    is_used boolean NOT NULL,
    phone character varying(255) NOT NULL,
    user_id bigint NOT NULL,
    CONSTRAINT otp_verifications_channel_check CHECK (((channel)::text = ANY ((ARRAY['PHONE'::character varying, 'EMAIL'::character varying])::text[])))
);

CREATE SEQUENCE otp_verifications_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE otp_verifications_id_seq OWNED BY otp_verifications.id;

CREATE TABLE scheduled_discounts (
    id bigint NOT NULL,
    days_of_week character varying(255) NOT NULL,
    discount_percent numeric(5,2) NOT NULL,
    end_time time(6) without time zone NOT NULL,
    is_active boolean,
    label character varying(255) NOT NULL,
    start_time time(6) without time zone NOT NULL,
    item_id bigint NOT NULL
);

CREATE SEQUENCE scheduled_discounts_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE scheduled_discounts_id_seq OWNED BY scheduled_discounts.id;

CREATE TABLE store_schedules (
    id bigint NOT NULL,
    close_time time(6) without time zone,
    day_of_week character varying(255) NOT NULL,
    is_closed boolean,
    open_time time(6) without time zone,
    merchant_id bigint NOT NULL,
    CONSTRAINT store_schedules_day_of_week_check CHECK (((day_of_week)::text = ANY ((ARRAY['MONDAY'::character varying, 'TUESDAY'::character varying, 'WEDNESDAY'::character varying, 'THURSDAY'::character varying, 'FRIDAY'::character varying, 'SATURDAY'::character varying, 'SUNDAY'::character varying])::text[])))
);

CREATE SEQUENCE store_schedules_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE store_schedules_id_seq OWNED BY store_schedules.id;

CREATE TABLE users (
    id bigint NOT NULL,
    created_at timestamp(6) without time zone,
    debt_amount numeric(38,2),
    driver_license_back_url character varying(255),
    driver_license_front_url character varying(255),
    driver_mode character varying(255),
    driver_photo_url character varying(255),
    email character varying(255) NOT NULL,
    email_verify_sent_at timestamp(6) without time zone,
    email_verify_token_hash character varying(64),
    full_name character varying(255) NOT NULL,
    is_active boolean,
    is_blocked boolean,
    is_email_verified boolean,
    is_online boolean,
    is_phone_verified boolean,
    national_id_url character varying(255),
    password character varying(255) NOT NULL,
    password_changed_at timestamp(6) without time zone,
    phone character varying(255) NOT NULL,
    photo_url character varying(255),
    role character varying(255) NOT NULL,
    store_address character varying(255),
    store_latitude double precision,
    store_longitude double precision,
    terms_accepted_at timestamp(6) without time zone,
    terms_version character varying(20),
    updated_at timestamp(6) without time zone,
    vehicle_paper_url character varying(255),
    vehicle_plate character varying(255),
    vehicle_type character varying(255),
    verification_status character varying(255),
    CONSTRAINT users_driver_mode_check CHECK (((driver_mode)::text = ANY ((ARRAY['PEOPLE'::character varying, 'PACKAGE'::character varying, 'HYBRID'::character varying])::text[]))),
    CONSTRAINT users_role_check CHECK (((role)::text = ANY ((ARRAY['MERCHANT'::character varying, 'DRIVER'::character varying, 'CUSTOMER'::character varying, 'ADMIN'::character varying])::text[]))),
    CONSTRAINT users_verification_status_check CHECK (((verification_status)::text = ANY ((ARRAY['PENDING'::character varying, 'SUBMITTED'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying])::text[])))
);

CREATE SEQUENCE users_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;

ALTER SEQUENCE users_id_seq OWNED BY users.id;

ALTER TABLE ONLY categories ALTER COLUMN id SET DEFAULT nextval('categories_id_seq'::regclass);

ALTER TABLE ONLY device_tokens ALTER COLUMN id SET DEFAULT nextval('device_tokens_id_seq'::regclass);

ALTER TABLE ONLY item_addons ALTER COLUMN id SET DEFAULT nextval('item_addons_id_seq'::regclass);

ALTER TABLE ONLY item_modifier_groups ALTER COLUMN id SET DEFAULT nextval('item_modifier_groups_id_seq'::regclass);

ALTER TABLE ONLY items ALTER COLUMN id SET DEFAULT nextval('items_id_seq'::regclass);

ALTER TABLE ONLY ledger_entries ALTER COLUMN id SET DEFAULT nextval('ledger_entries_id_seq'::regclass);

ALTER TABLE ONLY message_logs ALTER COLUMN id SET DEFAULT nextval('message_logs_id_seq'::regclass);

ALTER TABLE ONLY modifier_options ALTER COLUMN id SET DEFAULT nextval('modifier_options_id_seq'::regclass);

ALTER TABLE ONLY offers ALTER COLUMN id SET DEFAULT nextval('offers_id_seq'::regclass);

ALTER TABLE ONLY order_feedback ALTER COLUMN id SET DEFAULT nextval('order_feedback_id_seq'::regclass);

ALTER TABLE ONLY order_item_lines ALTER COLUMN id SET DEFAULT nextval('order_item_lines_id_seq'::regclass);

ALTER TABLE ONLY orders ALTER COLUMN id SET DEFAULT nextval('orders_id_seq'::regclass);

ALTER TABLE ONLY otp_verifications ALTER COLUMN id SET DEFAULT nextval('otp_verifications_id_seq'::regclass);

ALTER TABLE ONLY scheduled_discounts ALTER COLUMN id SET DEFAULT nextval('scheduled_discounts_id_seq'::regclass);

ALTER TABLE ONLY store_schedules ALTER COLUMN id SET DEFAULT nextval('store_schedules_id_seq'::regclass);

ALTER TABLE ONLY users ALTER COLUMN id SET DEFAULT nextval('users_id_seq'::regclass);

ALTER TABLE ONLY categories
    ADD CONSTRAINT categories_pkey PRIMARY KEY (id);

ALTER TABLE ONLY device_tokens
    ADD CONSTRAINT device_tokens_pkey PRIMARY KEY (id);

ALTER TABLE ONLY exchange_rate
    ADD CONSTRAINT exchange_rate_pkey PRIMARY KEY (id);

ALTER TABLE ONLY item_addons
    ADD CONSTRAINT item_addons_pkey PRIMARY KEY (id);

ALTER TABLE ONLY item_modifier_groups
    ADD CONSTRAINT item_modifier_groups_pkey PRIMARY KEY (id);

ALTER TABLE ONLY items
    ADD CONSTRAINT items_pkey PRIMARY KEY (id);

ALTER TABLE ONLY ledger_entries
    ADD CONSTRAINT ledger_entries_pkey PRIMARY KEY (id);

ALTER TABLE ONLY message_logs
    ADD CONSTRAINT message_logs_pkey PRIMARY KEY (id);

ALTER TABLE ONLY modifier_options
    ADD CONSTRAINT modifier_options_pkey PRIMARY KEY (id);

ALTER TABLE ONLY offers
    ADD CONSTRAINT offers_pkey PRIMARY KEY (id);

ALTER TABLE ONLY order_feedback
    ADD CONSTRAINT order_feedback_pkey PRIMARY KEY (id);

ALTER TABLE ONLY order_item_lines
    ADD CONSTRAINT order_item_lines_pkey PRIMARY KEY (id);

ALTER TABLE ONLY orders
    ADD CONSTRAINT orders_pkey PRIMARY KEY (id);

ALTER TABLE ONLY otp_verifications
    ADD CONSTRAINT otp_verifications_pkey PRIMARY KEY (id);

ALTER TABLE ONLY scheduled_discounts
    ADD CONSTRAINT scheduled_discounts_pkey PRIMARY KEY (id);

ALTER TABLE ONLY store_schedules
    ADD CONSTRAINT store_schedules_pkey PRIMARY KEY (id);

ALTER TABLE ONLY order_feedback
    ADD CONSTRAINT uk_1innxlfe4w8vu0yyviwsikroh UNIQUE (order_id);

ALTER TABLE ONLY users
    ADD CONSTRAINT uk_6dotkott2kjsp8vw4d0m25fb7 UNIQUE (email);

ALTER TABLE ONLY orders
    ADD CONSTRAINT uk_8g2mgwcissw06kc3w5dtay7yr UNIQUE (tracking_code);

ALTER TABLE ONLY device_tokens
    ADD CONSTRAINT uk_device_token UNIQUE (fcm_token);

ALTER TABLE ONLY users
    ADD CONSTRAINT uk_du5v5sr43g5bfnji4vb8hg5s3 UNIQUE (phone);

ALTER TABLE ONLY users
    ADD CONSTRAINT uk_s32sbmxl9nf6enalcobt3bqd0 UNIQUE (email_verify_token_hash);

ALTER TABLE ONLY users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);

CREATE INDEX idx_category_merchant ON categories USING btree (merchant_id);

CREATE INDEX idx_device_token_user ON device_tokens USING btree (user_id);

CREATE INDEX idx_feedback_driver ON order_feedback USING btree (driver_id);

CREATE INDEX idx_feedback_merchant ON order_feedback USING btree (merchant_id);

CREATE INDEX idx_feedback_resolved ON order_feedback USING btree (resolved);

CREATE INDEX idx_item_category ON items USING btree (category_id);

CREATE INDEX idx_item_merchant ON items USING btree (merchant_id);

CREATE INDEX idx_item_name ON items USING btree (name);

CREATE INDEX idx_ledger_created ON ledger_entries USING btree (created_at);

CREATE INDEX idx_ledger_order ON ledger_entries USING btree (order_id);

CREATE INDEX idx_ledger_type ON ledger_entries USING btree (type);

CREATE INDEX idx_ledger_user ON ledger_entries USING btree (user_id);

CREATE INDEX idx_msglog_created ON message_logs USING btree (created_at);

CREATE INDEX idx_msglog_recipient ON message_logs USING btree (recipient_phone);

CREATE INDEX idx_msglog_status ON message_logs USING btree (status);

CREATE INDEX idx_msglog_type ON message_logs USING btree (message_type);

CREATE INDEX idx_offer_merchant ON offers USING btree (merchant_id);

CREATE INDEX idx_order_created ON orders USING btree (created_at);

CREATE INDEX idx_order_driver ON orders USING btree (driver_id);

CREATE INDEX idx_order_item_line_order ON order_item_lines USING btree (order_id);

CREATE INDEX idx_order_merchant ON orders USING btree (merchant_id);

CREATE INDEX idx_order_status ON orders USING btree (status);

CREATE INDEX idx_order_tracking ON orders USING btree (tracking_code);

CREATE INDEX idx_otp_phone ON otp_verifications USING btree (phone);

CREATE INDEX idx_otp_user ON otp_verifications USING btree (user_id);

CREATE INDEX idx_schedule_merchant ON store_schedules USING btree (merchant_id);

CREATE UNIQUE INDEX uq_ledger_driver_commission_per_order ON ledger_entries USING btree (order_id) WHERE ((category)::text = 'DRIVER_COMMISSION'::text);

CREATE UNIQUE INDEX ux_users_email_verify_token_hash ON users USING btree (email_verify_token_hash);

ALTER TABLE ONLY orders
    ADD CONSTRAINT fk1ehpd5jgscedxal38ltsqj4h6 FOREIGN KEY (driver_id) REFERENCES users(id);

ALTER TABLE ONLY offers
    ADD CONSTRAINT fk5ip05wgag8n8g1umah1am3g42 FOREIGN KEY (merchant_id) REFERENCES users(id);

ALTER TABLE ONLY ledger_entries
    ADD CONSTRAINT fk6vw5a0k43cjuxvn3t60dfxnf7 FOREIGN KEY (user_id) REFERENCES users(id);

ALTER TABLE ONLY offer_items
    ADD CONSTRAINT fk8yreue6p7nsg4ehb3xyedagnp FOREIGN KEY (item_id) REFERENCES items(id);

ALTER TABLE ONLY item_addons
    ADD CONSTRAINT fk9ipjy003cgo3223ybrwn40fdx FOREIGN KEY (item_id) REFERENCES items(id);

ALTER TABLE ONLY ledger_entries
    ADD CONSTRAINT fka2u3t7a9xkskcx2dqdc758ypw FOREIGN KEY (order_id) REFERENCES orders(id);

ALTER TABLE ONLY offer_categories
    ADD CONSTRAINT fkc435gqijv72uy7jibo3j8iyrb FOREIGN KEY (category_id) REFERENCES categories(id);

ALTER TABLE ONLY store_schedules
    ADD CONSTRAINT fkdrx809s0340y85va99iuqb84d FOREIGN KEY (merchant_id) REFERENCES users(id);

ALTER TABLE ONLY items
    ADD CONSTRAINT fkfh6l2a93k1lstaffqx083vkls FOREIGN KEY (merchant_id) REFERENCES users(id);

ALTER TABLE ONLY scheduled_discounts
    ADD CONSTRAINT fkhpkd1hff75si0km7gb5d0w2fv FOREIGN KEY (item_id) REFERENCES items(id);

ALTER TABLE ONLY modifier_options
    ADD CONSTRAINT fki7o50bvuvbto72dfi17c7w2si FOREIGN KEY (group_id) REFERENCES item_modifier_groups(id);

ALTER TABLE ONLY categories
    ADD CONSTRAINT fki8di1g148dd44d83cx24iispc FOREIGN KEY (merchant_id) REFERENCES users(id);

ALTER TABLE ONLY items
    ADD CONSTRAINT fkjcdcde7htb3tyjgouo4g9xbmr FOREIGN KEY (category_id) REFERENCES categories(id);

ALTER TABLE ONLY orders
    ADD CONSTRAINT fkkyq568su5xxhkp69o5hn9mx69 FOREIGN KEY (merchant_id) REFERENCES users(id);

ALTER TABLE ONLY item_modifier_groups
    ADD CONSTRAINT fkq6sb3pj4toyoohppg1xufhmbx FOREIGN KEY (item_id) REFERENCES items(id);

ALTER TABLE ONLY offer_categories
    ADD CONSTRAINT fkqvn9b3fmdudbojrko4ctw32wt FOREIGN KEY (offer_id) REFERENCES offers(id);

ALTER TABLE ONLY offer_items
    ADD CONSTRAINT fkr4q3fh2adcc2yg32yjmb7qrxl FOREIGN KEY (offer_id) REFERENCES offers(id);

ALTER TABLE ONLY orders
    ADD CONSTRAINT fksjfs85qf6vmcurlx43cnc16gy FOREIGN KEY (customer_id) REFERENCES users(id);

INSERT INTO exchange_rate (id, usd_to_lbp_rate, updated_at) VALUES (1, 89500.00, now());
