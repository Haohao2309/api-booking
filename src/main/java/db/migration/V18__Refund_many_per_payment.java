package db.migration;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * V6 made refunds.payment_id unique without a name. A date change can now refund part of a
 * payment and a later cancellation the rest, so one payment may have several refunds.
 *
 * <p>H2 backs the foreign key on payment_id with the unique index, so the key is dropped first,
 * then the unique constraint and any unique index left on the column, then the key is recreated
 * with a name and a plain index. Works on PostgreSQL and H2.
 */
public class V18__Refund_many_per_payment extends BaseJavaMigration {
  @Override
  public void migrate(Context context) throws Exception {
    var connection = context.getConnection();
    List<String> foreignKeys = constraints(connection, "FOREIGN KEY");
    List<String> uniques = constraints(connection, "UNIQUE");
    if (uniques.size() != 1) throw new IllegalStateException("Expected one unique constraint on refunds.payment_id");
    boolean h2 = connection.getMetaData().getDatabaseProductName().toLowerCase().contains("h2");
    try (var statement = connection.createStatement()) {
      for (String fk : foreignKeys) statement.execute("alter table refunds drop constraint " + quote(fk));
      statement.execute("alter table refunds drop constraint " + quote(uniques.getFirst()));
      if (h2) for (String index : h2UniqueIndexes(connection)) statement.execute("drop index " + quote(index));
      statement.execute(
          "alter table refunds add constraint fk_refund_payment foreign key(payment_id) references payments(id)");
      statement.execute("create index ix_refund_payment on refunds(payment_id)");
    }
  }

  /** Single-column constraints of the given type on refunds.payment_id. */
  private static List<String> constraints(Connection connection, String type) throws Exception {
    List<String> names = new ArrayList<>();
    try (var statement =
            connection.prepareStatement(
                "select tc.constraint_name from information_schema.table_constraints tc join"
                    + " information_schema.key_column_usage k on"
                    + " k.constraint_schema=tc.constraint_schema and"
                    + " k.constraint_name=tc.constraint_name and k.table_name=tc.table_name"
                    + " where lower(tc.table_name)='refunds' and tc.constraint_type=?"
                    + " and lower(tc.table_schema)='public' group by tc.constraint_name"
                    + " having count(*)=1 and max(lower(k.column_name))='payment_id'")) {
      statement.setString(1, type);
      try (var rs = statement.executeQuery()) {
        while (rs.next()) names.add(rs.getString(1));
      }
    }
    return names;
  }

  private static List<String> h2UniqueIndexes(Connection connection) throws Exception {
    List<String> names = new ArrayList<>();
    try (var statement =
            connection.prepareStatement(
                "select i.index_name from information_schema.indexes i join information_schema.index_columns c"
                    + " on c.index_schema=i.index_schema and c.index_name=i.index_name where"
                    + " lower(i.table_name)='refunds' and i.index_type_name='UNIQUE INDEX' group by"
                    + " i.index_name having count(*)=1 and max(lower(c.column_name))='payment_id'");
        var rs = statement.executeQuery()) {
      while (rs.next()) names.add(rs.getString(1));
    }
    return names;
  }

  private static String quote(String name) {
    return "\"" + name.replace("\"", "\"\"") + "\"";
  }
}
