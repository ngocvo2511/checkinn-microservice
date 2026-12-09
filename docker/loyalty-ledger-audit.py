"""Read-only clone audit. Private identifiers stay in ignored docker/logs, never stdout."""
import importlib.util
import json
import subprocess
from pathlib import Path

spec = importlib.util.spec_from_file_location('booking_security', Path(__file__).with_name('booking-security-smoke.py'))
h = importlib.util.module_from_spec(spec)
spec.loader.exec_module(h)


def main():
    h.verify_running_clone('user-service')
    query = """
      BEGIN TRANSACTION ISOLATION LEVEL REPEATABLE READ READ ONLY;
      WITH duplicate_accounts AS (
        SELECT user_id,count(*) AS rows FROM loyalty_points GROUP BY user_id HAVING count(*)>1
      ), duplicate_commands AS (
        SELECT booking_id,transaction_type,count(*) AS rows
        FROM points_transactions WHERE transaction_type IN ('EARN','USE')
        GROUP BY booking_id,transaction_type HAVING count(*)>1
      ), missing_receipts AS (
        SELECT t.id,t.user_id,t.booking_id,t.transaction_type,t.points FROM points_transactions t
        WHERE t.transaction_type IN ('EARN','USE') AND NOT EXISTS (
          SELECT 1 FROM loyalty_commands c WHERE c.booking_id=t.booking_id
          AND c.command_type=t.transaction_type AND c.user_id=t.user_id)
      ), review_rows_without_receipt AS (
        SELECT t.id,t.user_id,t.booking_id,t.transaction_type,t.points FROM points_transactions t
        WHERE t.transaction_type IN ('REVIEW_REWARD','REVERSE_REVIEW_REWARD') AND NOT EXISTS (
          SELECT 1 FROM loyalty_commands c WHERE c.booking_id=t.booking_id AND c.user_id=t.user_id
          AND c.command_type=CASE t.transaction_type WHEN 'REVIEW_REWARD' THEN 'REVIEW' ELSE 'REVIEW_REVOKE' END)
      ), review_receipts_without_rows AS (
        SELECT c.command_key,c.user_id,c.booking_id,c.command_type,c.result_points FROM loyalty_commands c
        WHERE c.command_type IN ('REVIEW','REVIEW_REVOKE') AND c.result_points>0 AND NOT EXISTS (
          SELECT 1 FROM points_transactions t WHERE t.booking_id=c.booking_id AND t.user_id=c.user_id
          AND t.points=c.result_points
          AND t.transaction_type=CASE c.command_type WHEN 'REVIEW' THEN 'REVIEW_REWARD' ELSE 'REVERSE_REVIEW_REWARD' END)
      ), order_ledger AS (
        SELECT user_id,booking_id AS order_id,transaction_type,sum(points) AS points FROM points_transactions
        WHERE transaction_type IN ('ORDER_USE','ORDER_EARN','ORDER_RETURN') GROUP BY user_id,booking_id,transaction_type
      ), order_receipts AS (
        SELECT c.user_id,c.parent_ref::uuid AS order_id,
          CASE c.command_type WHEN 'ORDER_COMMIT' THEN 'ORDER_USE' ELSE 'ORDER_EARN' END AS transaction_type,
          sum(c.result_points) AS points
        FROM loyalty_commands c WHERE c.command_type IN ('ORDER_COMMIT','ORDER_EARN') AND c.result_points>0
        GROUP BY 1,2,3
        UNION ALL
        SELECT c.user_id,r.order_id,'ORDER_RETURN',-sum(c.result_points)
        FROM loyalty_commands c JOIN points_reservations r ON r.booking_id::text=split_part(c.parent_ref,'|',1)
        WHERE c.command_type='ORDER_RETURN' GROUP BY 1,2
      ), order_ledger_receipt_mismatch AS (
        SELECT coalesce(l.user_id,r.user_id) AS user_id,coalesce(l.order_id,r.order_id) AS order_id,
          coalesce(l.transaction_type,r.transaction_type) AS transaction_type,l.points AS ledger_points,r.points AS receipt_points
        FROM order_ledger l FULL JOIN order_receipts r
          ON r.user_id=l.user_id AND r.order_id=l.order_id AND r.transaction_type=l.transaction_type
        WHERE l.points IS DISTINCT FROM r.points
      ), order_holds_past_deadline AS (
        SELECT booking_id AS reservation_id,user_id,order_id,points,hold_expires_at FROM points_reservations
        WHERE correlation_type='ORDER' AND state='HELD' AND hold_expires_at < now() - interval '1 day'
      ), order_returned_points_mismatch AS (
        SELECT r.booking_id AS reservation_id,r.user_id,r.order_id,r.returned_points,coalesce(sum(c.result_points),0) AS receipt_points
        FROM points_reservations r LEFT JOIN loyalty_commands c
          ON c.command_type='ORDER_RETURN' AND split_part(c.parent_ref,'|',1)=r.booking_id::text
        WHERE r.correlation_type='ORDER'
        GROUP BY r.booking_id,r.user_id,r.order_id,r.returned_points
        HAVING r.returned_points<>coalesce(sum(c.result_points),0)
      ), journal AS (
        SELECT user_id,sum(CASE WHEN transaction_type IN ('EARN','REVIEW_REWARD','ORDER_EARN') THEN points
          WHEN transaction_type IN ('REVERSE_EARN','REVERSE_REVIEW_REWARD') THEN -points ELSE 0 END) AS earned,
          sum(CASE WHEN transaction_type IN ('USE','REVERSE_USE','ORDER_USE','ORDER_RETURN') THEN points ELSE 0 END) AS used
        FROM points_transactions GROUP BY user_id
      ), opening_differences AS (
        SELECT p.user_id,p.total_points,p.used_points,coalesce(j.earned,0) AS journal_earned,
          coalesce(j.used,0) AS journal_used FROM loyalty_points p LEFT JOIN journal j ON j.user_id=p.user_id
        WHERE p.total_points<>coalesce(j.earned,0) OR p.used_points<>coalesce(j.used,0)
      ) SELECT json_build_object(
        'duplicate_accounts', (SELECT coalesce(json_agg(d),'[]') FROM duplicate_accounts d),
        'duplicate_earn_use', (SELECT coalesce(json_agg(d),'[]') FROM duplicate_commands d),
        'earn_use_without_receipt', (SELECT coalesce(json_agg(d),'[]') FROM missing_receipts d),
        'review_reward_without_receipt', (SELECT coalesce(json_agg(d),'[]') FROM review_rows_without_receipt d),
        'review_receipt_without_ledger_row', (SELECT coalesce(json_agg(d),'[]') FROM review_receipts_without_rows d),
        'order_ledger_receipt_mismatch', (SELECT coalesce(json_agg(d),'[]') FROM order_ledger_receipt_mismatch d),
        'order_holds_past_deadline', (SELECT coalesce(json_agg(d),'[]') FROM order_holds_past_deadline d),
        'order_returned_points_mismatch', (SELECT coalesce(json_agg(d),'[]') FROM order_returned_points_mismatch d),
        'unverified_opening_differences', (SELECT coalesce(json_agg(d),'[]') FROM opening_differences d)
      ); ROLLBACK;
    """
    result = subprocess.run(h.COMPOSE + ['exec', '-T', 'postgres-test', 'psql', '-X', '-U', 'checkinn_test',
                            '-d', 'checkinn_user', '-qAtc', query], capture_output=True, text=True, encoding='utf-8', timeout=45)
    if result.returncode: raise RuntimeError('Read-only clone audit failed')
    details = json.loads(result.stdout)
    report = {'scope': 'checkinn-test user clone only', 'mode': 'read-only repeatable-read',
              'decision': 'REVIEW_REQUIRED; no automatic correction or historical backfill',
              'note': 'Opening differences may include legitimate historical opening balances; provenance is required.',
              'counts': {key: len(rows) for key, rows in details.items()}, 'private_details': details}
    destination = Path(__file__).parent / 'logs' / 'loyalty-ledger-audit-private.json'
    destination.parent.mkdir(exist_ok=True)
    destination.write_text(json.dumps(report, indent=2), encoding='utf-8')
    print(json.dumps({'audit': 'PASS', 'scope': report['scope'], 'mode': report['mode'], 'counts': report['counts']}))


if __name__ == '__main__':
    try:
        main()
    except Exception as error:
        print(json.dumps({'audit': 'ERROR', 'type': type(error).__name__}))
        raise SystemExit(1)
