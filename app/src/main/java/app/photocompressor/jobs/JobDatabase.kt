package app.photocompressor.jobs

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.photocompressor.jobs.JobSchema.Items
import app.photocompressor.jobs.JobSchema.Jobs
import app.photocompressor.jobs.JobSchema.Sources

/** Table and column names of the local job database. Enum-valued columns store the enum constant name. */
internal object JobSchema {
    const val DB_NAME = "jobs.db"
    const val DB_VERSION = 1

    object Jobs {
        const val TABLE = "jobs"
        const val ID = "id"
        const val KIND = "kind"
        const val STATUS = "status"
        const val SETTINGS_JSON = "settings_json"
        const val CREATED_AT = "created_at"
        const val UPDATED_AT = "updated_at"
        const val STATUS_MESSAGE = "status_message"
        const val CURRENT_ITEM_NAME = "current_item_name"

        /** Next item position to hand out (items are appended while folders are scanned). */
        const val NEXT_POSITION = "next_position"
    }

    object Sources {
        const val TABLE = "job_sources"
        const val ID = "id"
        const val JOB_ID = "job_id"
        const val POSITION = "position"
        const val JSON = "json"

        /** The URI the source holds a grant for (image URI or folder tree URI); used to release grants. */
        const val URI = "uri"
        const val SCANNED = "scanned"
    }

    object Items {
        const val TABLE = "items"
        const val ID = "id"
        const val JOB_ID = "job_id"
        const val SOURCE_ID = "source_id"
        const val POSITION = "position"
        const val SOURCE_URI = "source_uri"

        /** Tree URI of the folder source this item was found in (null for individually picked images). */
        const val SOURCE_TREE_URI = "source_tree_uri"

        /** 1 for a synthetic item standing for a folder that could not be enumerated. */
        const val IS_FOLDER_PLACEHOLDER = "is_folder_placeholder"
        const val DISPLAY_NAME = "display_name"
        const val MIME_TYPE = "mime_type"
        const val ORIGINAL_BYTES = "original_bytes"
        const val ORIGINAL_WIDTH = "original_width"
        const val ORIGINAL_HEIGHT = "original_height"
        const val ORIGINAL_FORMAT = "original_format"
        const val STATUS = "status"
        const val REASON = "reason"
        const val MESSAGE = "message"
        const val OUTPUT_URI = "output_uri"
        const val OUTPUT_DISPLAY_NAME = "output_display_name"
        const val OUTPUT_LOCATION = "output_location"
        const val OUTPUT_BYTES = "output_bytes"
        const val OUTPUT_WIDTH = "output_width"
        const val OUTPUT_HEIGHT = "output_height"
        const val OUTPUT_FORMAT = "output_format"
        const val FREED_BYTES = "freed_bytes"
        const val ORIGINAL_DELETION_PENDING = "original_deletion_pending"
        const val ATTEMPTS = "attempts"
    }
}

/** SQLite helper: WAL journaling, foreign keys with cascading deletes, indexes for the hot queries. */
internal class JobDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, JobSchema.DB_NAME, null, JobSchema.DB_VERSION) {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        run {
            db.execSQL(
                """
                CREATE TABLE ${Jobs.TABLE} (
                    ${Jobs.ID} INTEGER PRIMARY KEY AUTOINCREMENT,
                    ${Jobs.KIND} TEXT NOT NULL,
                    ${Jobs.STATUS} TEXT NOT NULL,
                    ${Jobs.SETTINGS_JSON} TEXT NOT NULL,
                    ${Jobs.CREATED_AT} INTEGER NOT NULL,
                    ${Jobs.UPDATED_AT} INTEGER NOT NULL,
                    ${Jobs.STATUS_MESSAGE} TEXT,
                    ${Jobs.CURRENT_ITEM_NAME} TEXT,
                    ${Jobs.NEXT_POSITION} INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE ${Sources.TABLE} (
                    ${Sources.ID} INTEGER PRIMARY KEY AUTOINCREMENT,
                    ${Sources.JOB_ID} INTEGER NOT NULL REFERENCES ${Jobs.TABLE}(${Jobs.ID}) ON DELETE CASCADE,
                    ${Sources.POSITION} INTEGER NOT NULL,
                    ${Sources.JSON} TEXT NOT NULL,
                    ${Sources.URI} TEXT NOT NULL,
                    ${Sources.SCANNED} INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE ${Items.TABLE} (
                    ${Items.ID} INTEGER PRIMARY KEY AUTOINCREMENT,
                    ${Items.JOB_ID} INTEGER NOT NULL REFERENCES ${Jobs.TABLE}(${Jobs.ID}) ON DELETE CASCADE,
                    ${Items.SOURCE_ID} INTEGER,
                    ${Items.POSITION} INTEGER NOT NULL,
                    ${Items.SOURCE_URI} TEXT NOT NULL,
                    ${Items.SOURCE_TREE_URI} TEXT,
                    ${Items.IS_FOLDER_PLACEHOLDER} INTEGER NOT NULL DEFAULT 0,
                    ${Items.DISPLAY_NAME} TEXT NOT NULL,
                    ${Items.MIME_TYPE} TEXT,
                    ${Items.ORIGINAL_BYTES} INTEGER,
                    ${Items.ORIGINAL_WIDTH} INTEGER,
                    ${Items.ORIGINAL_HEIGHT} INTEGER,
                    ${Items.ORIGINAL_FORMAT} TEXT,
                    ${Items.STATUS} TEXT NOT NULL,
                    ${Items.REASON} TEXT NOT NULL,
                    ${Items.MESSAGE} TEXT,
                    ${Items.OUTPUT_URI} TEXT,
                    ${Items.OUTPUT_DISPLAY_NAME} TEXT,
                    ${Items.OUTPUT_LOCATION} TEXT,
                    ${Items.OUTPUT_BYTES} INTEGER,
                    ${Items.OUTPUT_WIDTH} INTEGER,
                    ${Items.OUTPUT_HEIGHT} INTEGER,
                    ${Items.OUTPUT_FORMAT} TEXT,
                    ${Items.FREED_BYTES} INTEGER NOT NULL DEFAULT 0,
                    ${Items.ORIGINAL_DELETION_PENDING} INTEGER NOT NULL DEFAULT 0,
                    ${Items.ATTEMPTS} INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX idx_items_job_position ON ${Items.TABLE}(${Items.JOB_ID}, ${Items.POSITION})")
            db.execSQL("CREATE INDEX idx_items_job_status ON ${Items.TABLE}(${Items.JOB_ID}, ${Items.STATUS})")
            // De-duplicates items by source URI within a job (re-scans of a half-scanned folder, repeated picks).
            db.execSQL(
                "CREATE UNIQUE INDEX idx_items_job_source ON ${Items.TABLE}(${Items.JOB_ID}, ${Items.SOURCE_URI})",
            )
            db.execSQL("CREATE INDEX idx_items_source_uri ON ${Items.TABLE}(${Items.SOURCE_URI})")
            db.execSQL("CREATE INDEX idx_sources_job ON ${Sources.TABLE}(${Sources.JOB_ID}, ${Sources.POSITION})")
            db.execSQL("CREATE INDEX idx_jobs_status ON ${Jobs.TABLE}(${Jobs.STATUS})")
            db.execSQL("CREATE INDEX idx_jobs_created ON ${Jobs.TABLE}(${Jobs.CREATED_AT})")
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Version 1 is the first schema; future migrations go here.
    }
}
