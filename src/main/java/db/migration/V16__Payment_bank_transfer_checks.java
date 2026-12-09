package db.migration;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * V6 created the payments provider and status checks without names. Find them on PostgreSQL and
 * H2, drop them and add named checks that allow VietQR bank transfers and expired payment requests.
 */
public class V16__Payment_bank_transfer_checks extends BaseJavaMigration {
  @Override
  public void migrate(Context context) throws Exception {
    var connection = context.getConnection();
    List<String> provider = new ArrayList<>();
    List<String> status = new ArrayList<>();
    try (var statement =
            connection.prepareStatement(
                "select tc.constraint_name,cc.check_clause from"
                    + " information_schema.table_constraints tc join"
                    + " information_schema.check_constraints cc on"
                    + " tc.constraint_catalog=cc.constraint_catalog and"
                    + " tc.constraint_schema=cc.constraint_schema and"
                    + " tc.constraint_name=cc.constraint_name where lower(tc.table_name)='payments'"
                    + " and tc.constraint_type='CHECK' and lower(tc.table_schema)='public'");
        var rs = statement.executeQuery()) {
      while (rs.next()) {
        String clause = rs.getString(2).toLowerCase(Locale.ROOT);
        if (clause.contains("'stripe'") && clause.contains("'vnpay'")) provider.add(rs.getString(1));
        else if (clause.contains("'paid'") && clause.contains("'failed'")) status.add(rs.getString(1));
      }
    }
    if (provider.size() != 1 || status.size() != 1)
      throw new IllegalStateException("Expected one payment provider and one status constraint");
    try (var statement = connection.createStatement()) {
      statement.execute("alter table payments drop constraint " + quote(provider.getFirst()));
      statement.execute("alter table payments drop constraint " + quote(status.getFirst()));
      statement.execute(
          "alter table payments add constraint ck_payment_provider check(provider in"
              + " ('STRIPE','VNPAY','VIETQR'))");
      statement.execute(
          "alter table payments add constraint ck_payment_status check(status in"
              + " ('PENDING','PAID','FAILED','EXPIRED'))");
    }
  }

  private static String quote(String name) {
    return "\"" + name.replace("\"", "\"\"") + "\"";
  }
}
