package `is`.walt.passes.storage

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.sql.Connection
import java.sql.SQLException

/**
 * The v8 -> v9 hop on stock `sqlite-jdbc`, as [PassArchivesMigrationTest] does for v7 -> v8: the
 * `pass_localized_images` table, with every row a v8 database held left as it was.
 */
class PassLocalizedImagesMigrationTest {

    private fun applyV8ToV9(conn: Connection) {
        conn.createStatement().use { stmt ->
            for (sql in Schema.MIGRATIONS.getValue(8)) stmt.execute(sql)
        }
    }

    private fun insertPass(conn: Connection, id: Long) {
        conn.prepareStatement(
            "INSERT INTO ${Schema.Tables.PASSES}" +
                "(id, type, serial_number, organization_name, description, voided, " +
                "signature_status_kind, pass_json, created_at_epoch_ms, updated_at_epoch_ms) " +
                "VALUES (?, 'BoardingPass', 'S$id', 'AcmeAir', 'desc', 0, 'AppleVerified', x'00', 100, 200)",
        ).use { ps ->
            ps.setLong(1, id)
            ps.executeUpdate()
        }
    }

    private fun insertLocalizedImage(conn: Connection, passId: Long, tag: String, role: String) {
        conn.prepareStatement(
            "INSERT INTO ${Schema.Tables.PASS_LOCALIZED_IMAGES} (pass_id, locale_tag, role, bytes) " +
                "VALUES (?, ?, ?, x'89504e47')",
        ).use { ps ->
            ps.setLong(1, passId)
            ps.setString(2, tag)
            ps.setString(3, role)
            ps.executeUpdate()
        }
    }

    private fun columns(conn: Connection, table: String): List<String> {
        val out = mutableListOf<String>()
        conn.createStatement().use { stmt ->
            val rs = stmt.executeQuery("PRAGMA table_info($table)")
            while (rs.next()) out += rs.getString("name")
        }
        return out
    }

    private fun countRows(conn: Connection, table: String): Int =
        conn.createStatement().use { stmt ->
            stmt.executeQuery("SELECT COUNT(*) FROM $table").also { it.next() }.getInt(1)
        }

    @Test
    fun migrationFromV8IntroducesTheLocalizedImagesTable() {
        openDbAtVersion(8).use { conn ->
            applyV8ToV9(conn)
            assertThat(columns(conn, Schema.Tables.PASS_LOCALIZED_IMAGES))
                .containsExactly("pass_id", "locale_tag", "role", "bytes")
        }
    }

    @Test
    fun migrationFromV8LeavesThePassAndImageTablesUntouched() {
        openDbAtVersion(8).use { conn ->
            val passesBefore = columns(conn, Schema.Tables.PASSES)
            val imagesBefore = columns(conn, Schema.Tables.PASS_IMAGES)
            applyV8ToV9(conn)
            assertThat(columns(conn, Schema.Tables.PASSES)).isEqualTo(passesBefore)
            assertThat(columns(conn, Schema.Tables.PASS_IMAGES)).isEqualTo(imagesBefore)
        }
    }

    @Test
    fun preexistingV8PassSurvivesWithItsChildrenAndNoLocalizedImages() {
        openDbAtVersion(8).use { conn ->
            insertPass(conn, id = 42L)
            conn.prepareStatement(
                "INSERT INTO ${Schema.Tables.PASS_IMAGES} (pass_id, role, bytes) VALUES (42, 'Logo', x'00')",
            ).use { it.executeUpdate() }
            conn.prepareStatement(
                "INSERT INTO ${Schema.Tables.PASS_LOCALES} (pass_id, locale_tag, strings_json) " +
                    "VALUES (42, 'en', x'00')",
            ).use { it.executeUpdate() }
            conn.prepareStatement(
                "INSERT INTO ${Schema.Tables.PASS_ARCHIVES} (pass_id, bytes) VALUES (42, x'504b0304')",
            ).use { it.executeUpdate() }

            applyV8ToV9(conn)

            assertThat(countRows(conn, Schema.Tables.PASSES)).isEqualTo(1)
            assertThat(countRows(conn, Schema.Tables.PASS_IMAGES)).isEqualTo(1)
            assertThat(countRows(conn, Schema.Tables.PASS_LOCALES)).isEqualTo(1)
            assertThat(countRows(conn, Schema.Tables.PASS_ARCHIVES)).isEqualTo(1)
            assertThat(countRows(conn, Schema.Tables.PASS_LOCALIZED_IMAGES)).isEqualTo(0)
        }
    }

    @Test
    fun aLocalizedImageIsKeyedByPassLocaleAndRole() {
        openDbAtVersion(8).use { conn ->
            applyV8ToV9(conn)
            insertPass(conn, id = 1L)
            insertLocalizedImage(conn, passId = 1L, tag = "en", role = "Logo")
            insertLocalizedImage(conn, passId = 1L, tag = "en", role = "LogoRetina")
            insertLocalizedImage(conn, passId = 1L, tag = "de", role = "Logo")

            val duplicate = runCatching { insertLocalizedImage(conn, passId = 1L, tag = "en", role = "Logo") }
            assertThat(duplicate.exceptionOrNull()).isInstanceOf(SQLException::class.java)
            assertThat(countRows(conn, Schema.Tables.PASS_LOCALIZED_IMAGES)).isEqualTo(3)
        }
    }

    @Test
    fun localizedImagesCascadeOnPassDelete() {
        openDbAtVersion(8).use { conn ->
            applyV8ToV9(conn)
            insertPass(conn, id = 1L)
            insertPass(conn, id = 2L)
            insertLocalizedImage(conn, passId = 1L, tag = "en", role = "Logo")
            insertLocalizedImage(conn, passId = 2L, tag = "en", role = "Logo")

            conn.prepareStatement("DELETE FROM ${Schema.Tables.PASSES} WHERE id = 1").use { it.executeUpdate() }

            assertThat(countRows(conn, Schema.Tables.PASS_LOCALIZED_IMAGES)).isEqualTo(1)
        }
    }
}
