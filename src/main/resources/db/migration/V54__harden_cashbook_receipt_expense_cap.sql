-- Enforce receipt payment cap on fresh linked cashbook expense inserts without mutating legacy rows.
CREATE OR REPLACE FUNCTION guard_cashbook_expense_history() RETURNS trigger AS $$
DECLARE category cashbook_categories%ROWTYPE;
DECLARE receipt stock_documents%ROWTYPE;
DECLARE posted_sum NUMERIC(18,2);
BEGIN
    IF TG_OP='DELETE' THEN
        RAISE EXCEPTION 'Cashbook expense history cannot be deleted'
            USING ERRCODE='23514', CONSTRAINT='ck_cashbook_expense_immutable';
    END IF;
    IF TG_OP='INSERT' THEN
        IF NEW.status <> 'POSTED' THEN
            RAISE EXCEPTION 'A new expense must be POSTED'
                USING ERRCODE='23514', CONSTRAINT='ck_cashbook_expense_transition';
        END IF;
        SELECT * INTO category FROM cashbook_categories WHERE id=NEW.category_id;
        IF NOT FOUND OR category.type <> 'EXPENSE' OR NOT category.active THEN
            RAISE EXCEPTION 'Expense category is invalid'
                USING ERRCODE='23514', CONSTRAINT='ck_cashbook_expense_category';
        END IF;
        IF NEW.stock_document_id IS NOT NULL THEN
            SELECT * INTO receipt FROM stock_documents
                WHERE restaurant_id=NEW.restaurant_id AND id=NEW.stock_document_id;
            IF NOT FOUND OR receipt.document_type <> 'RECEIPT' OR receipt.status <> 'CONFIRMED'
                    OR category.code <> 'INGREDIENT_PURCHASE'
                    OR NEW.source_document_code IS DISTINCT FROM receipt.document_code
                    OR NEW.source_currency_code IS DISTINCT FROM receipt.currency_code
                    OR (receipt.currency_code IS NOT NULL AND NEW.currency_code <> receipt.currency_code) THEN
                RAISE EXCEPTION 'Expense receipt linkage is invalid'
                    USING ERRCODE='23514', CONSTRAINT='ck_cashbook_expense_receipt';
            END IF;
            SELECT COALESCE(SUM(amount), 0) INTO posted_sum
                FROM cashbook_expenses
                WHERE restaurant_id=NEW.restaurant_id
                  AND stock_document_id=NEW.stock_document_id
                  AND status='POSTED';
            IF receipt.total_cost <= 0 OR (posted_sum + NEW.amount) > receipt.total_cost THEN
                RAISE EXCEPTION 'Total posted expenses cannot exceed receipt total cost'
                    USING ERRCODE='23514', CONSTRAINT='ck_cashbook_expense_receipt_cap';
            END IF;
        END IF;
        RETURN NEW;
    END IF;
    IF (to_jsonb(NEW) - ARRAY['status','voided_by','voided_at','void_reason','updated_at','version'])
            IS DISTINCT FROM
       (to_jsonb(OLD) - ARRAY['status','voided_by','voided_at','void_reason','updated_at','version']) THEN
        RAISE EXCEPTION 'Cashbook expense financial fields are immutable'
            USING ERRCODE='23514', CONSTRAINT='ck_cashbook_expense_immutable';
    END IF;
    IF OLD.status <> 'POSTED' OR NEW.status <> 'VOIDED' THEN
        RAISE EXCEPTION 'Cashbook expenses only transition from POSTED to VOIDED'
            USING ERRCODE='23514', CONSTRAINT='ck_cashbook_expense_transition';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;
