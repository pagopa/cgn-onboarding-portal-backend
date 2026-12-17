DROP VIEW IF EXISTS eyca_data_export;

CREATE VIEW eyca_data_export AS
SELECT
    distinct on (d.discount_k) "discount_id",
    row_number() over () as "id",
	d.state as "state",
    REPLACE(REPLACE(cat.categories :: text, '{', ''), '}', '') as "categories",
    p.profile_k as "profile_id",
	COALESCE(NULLIF(p.name,''), NULLIF(p.full_name,'')) AS vendor,
    d.eyca_update_id AS "eyca_update_id",
    d.name_en as "name",
    d.start_date as "start_date",
    d.end_date as "end_date",
    d.name as "name_local",
    COALESCE(NULLIF(NULLIF(TRIM(d.description_en), ''), '-'), d.name_en) as "text",
    COALESCE(NULLIF(NULLIF(TRIM(d.description), ''), '-'), d.name) as "text_local",
    COALESCE(
        NULLIF(NULLIF(TRIM(d.condition_en), ''), '-'),
        'Valid until ' || to_char(d.end_date, 'YYYY-MM-DD') || '.'
    ) as "terms_and_conditions",
    COALESCE(
        NULLIF(NULLIF(TRIM(d.condition), ''), '-'),
        'Valido fino al ' || to_char(d.end_date, 'DD/MM/YYYY') || '.'
    ) as "terms_and_conditions_local",
    (
        CASE
            WHEN p.discount_code_type IS NULL THEN 'Show your EYCA card at the point of sale.'
            WHEN p.discount_code_type IN ('STATIC', 'BUCKET') THEN 'Log in with your EYCA card to retrieve the discount code, then use it on the partner''s website.'
            WHEN p.discount_code_type = 'LANDINGPAGE' THEN 'Log in with your EYCA card to retrieve the link to the partner''s offer.'
            ELSE 'Show your EYCA card at the point of sale.'
        END
    ) as "instructions",
    (
        CASE
            WHEN p.discount_code_type IS NULL THEN 'Per accedere all''agevolazione, mostra la tua carta EYCA presso il punto vendita.'
            WHEN p.discount_code_type IN ('STATIC', 'BUCKET') THEN 'Accedi con la tua carta EYCA per recuperare il codice sconto, poi usalo sul sito del partner.'
            WHEN p.discount_code_type = 'LANDINGPAGE' THEN 'Accedi con la tua carta EYCA per recuperare il link all''offerta del partner.'
            ELSE 'Per accedere all''agevolazione, mostra la tua carta EYCA presso il punto vendita.'
        END
    ) as "instructions_local",
    COALESCE(
        NULLIF(NULLIF(TRIM(p.description_en), ''), '-'),
        'Partner of Carta Giovani Nazionale, the Italian youth card.'
    ) as "brand_description",
    p.description as "brand_description_local",
    '' as "email",
    '' as "phone",
    CASE
        WHEN NULLIF(TRIM(p.website_url), '') IS NULL
            THEN (SELECT param_value FROM param WHERE param_group = 'SEND_DISCOUNTS_EYCA_JOB' AND param_key = 'fallback_web')
        WHEN TRIM(p.website_url) ~* '^https?://'
            THEN TRIM(p.website_url)
        ELSE 'https://' || TRIM(p.website_url)
    END as "web",
    '' as "tags",
    COALESCE((SELECT param_value FROM param WHERE param_group = 'SEND_DISCOUNTS_EYCA_JOB' AND param_key = 'prefix_image_source__web'), '') || ag.image_url as "image",
	l.live as "live",
    '' as "location_local_id",
    ad.full_address as "street",
    '' as "city",
    '' as "zip",
    '' as "country",
    '' as "region",
    '' as "latitude",
    '' as "longitude",
	p.sales_channel as "sales_channel",
    (
        CASE
            WHEN p.discount_code_type IS NULL THEN 'SHOP'
            WHEN p.discount_code_type = 'STATIC' THEN 'STATIC CODE'
            WHEN p.discount_code_type = 'LANDINGPAGE' THEN 'LANDING PAGE'
            WHEN p.discount_code_type = 'BUCKET' THEN 'LIST OF STATIC CODES'
        END
    ) AS "discount_type",
    d.static_code as "static_code",
    d.landing_page_url as "landing_page_url",
    d.landing_page_referrer as "landing_page_referrer",
    d.eyca_landing_page_url as "eyca_landing_page_url",
    d.eyca_email_update_required as "eyca_email_update_required",
    p.referent_fk as "referent"
	FROM
	(
		SELECT CASE
			WHEN state = 'PUBLISHED'
			AND start_date <= CURRENT_DATE
			AND end_date >= CURRENT_DATE THEN 'Y'
		ELSE 'N'
		END as "live",
		sd.discount_k AS "discount_id"
		FROM discount sd
	) as L,

    agreement ag
    INNER JOIN discount d ON d.agreement_fk = ag.agreement_k
    INNER JOIN profile p ON p.agreement_fk = ag.agreement_k
    INNER JOIN (
        select
            dpc.discount_fk,
            array_agg(DISTINCT eyca_map.eyca_cat ORDER BY eyca_map.eyca_cat) as categories
        from
            discount_product_category dpc
            INNER JOIN (
                SELECT
                    *
                FROM
                    (
                        VALUES
                            ('BANKING_SERVICES', 'SV'),
                            ('CULTURE_AND_ENTERTAINMENT', 'CU'),
                            ('CULTURE_AND_ENTERTAINMENT', 'ET'),
                            ('CULTURE_AND_ENTERTAINMENT', 'FS'),
                            ('CULTURE_AND_ENTERTAINMENT', 'FD'),
                            ('CULTURE_AND_ENTERTAINMENT', 'GO'),
                            ('HEALTH', 'HE'),
                            ('HEALTH', 'HB'),
                            ('HOME', 'SV'),
                            ('HOME', 'SH'),
                            ('JOB_OFFERS', 'LR'),
                            ('JOB_OFFERS', 'SV'),
                            ('LEARNING', 'LR'),
                            ('SPORTS', 'SP'),
                            ('SUSTAINABLE_MOBILITY', 'TT'),
                            ('TELEPHONY_AND_INTERNET', 'SV'),
                            ('TELEPHONY_AND_INTERNET', 'SH'),
                            ('TRAVELLING', 'TT'),
                            ('TRAVELLING', 'HT')
                    ) AS ec (cat, eyca_cat)
            ) eyca_map ON eyca_map.cat = dpc.product_category :: text
        group by
            dpc.discount_fk
    ) as cat ON cat.discount_fk = d.discount_k
    LEFT JOIN address ad ON ad.profile_fk = p.profile_k
WHERE
d.visible_on_eyca = true
AND (l.live = 'Y'
	OR (l.live = 'N'
		AND d.eyca_update_id IS NOT NULL))
AND l.discount_id = d.discount_k
AND (
    sales_channel ='OFFLINE'
    OR
    (p.sales_channel IN ('ONLINE', 'BOTH')
		AND (
            p.discount_code_type IN ('STATIC', 'BUCKET')
            OR
            (p.discount_code_type = 'LANDINGPAGE' AND d.eyca_landing_page_url IS NOT NULL)
        ))
)