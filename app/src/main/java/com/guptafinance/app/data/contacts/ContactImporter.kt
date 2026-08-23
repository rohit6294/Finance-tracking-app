package com.guptafinance.app.data.contacts

import android.Manifest
import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import com.guptafinance.app.capture.parser.TextNormalizer
import com.guptafinance.app.data.TransactionRunner
import com.guptafinance.app.data.dao.PersonAliasDao
import com.guptafinance.app.data.dao.PersonDao
import com.guptafinance.app.data.entity.PersonEntity
import com.guptafinance.app.data.repo.MasterDataRepository
import com.guptafinance.app.domain.model.AliasKind
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Brings phone contacts in as people, so a friend can be picked rather than typed.
 *
 * This is also what makes automatic recognition work at all. When a bank texts
 * "sent to KARAN SHARMA", the app can only know who that is if a person named Karan Sharma
 * exists with that name recorded as an alias — and asking the user to type their friends in
 * by hand before the app becomes useful is the kind of setup cost that gets an app deleted.
 *
 * ### Read-only, on demand, and never uploaded
 *
 * `READ_CONTACTS` is the most sensitive permission this app asks for, so three things are
 * true about how it is used. The contacts provider is only ever read. The read happens when
 * the user taps sync, not silently on launch. And there is no `INTERNET` permission in the
 * manifest, so nothing read here can leave the phone even in principle.
 *
 * ### Why sync is a button rather than automatic
 *
 * A phonebook has hundreds of entries and a ledger has a dozen people in it. Importing every
 * contact on first launch would fill the People screen with names the user will never record a
 * transaction against, and bury the four who owe them money. So the full sync is an explicit
 * action in Settings, and [importContact] exists for the ordinary path — the contact picker,
 * which adds one person at the moment they are actually needed.
 */
class ContactImporter(
    private val context: Context,
    private val people: PersonDao,
    private val aliases: PersonAliasDao,
    private val master: MasterDataRepository,
    private val transactions: TransactionRunner,
    private val now: () -> Long = { System.currentTimeMillis() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {

    sealed interface SyncResult {
        /** The permission is not granted. The caller should ask, then try again. */
        data object PermissionDenied : SyncResult

        /**
         * The permission was granted a moment ago and revoked mid-read, or the provider
         * refused. Distinguished from [PermissionDenied] because re-asking will not help.
         */
        data class Failed(val reason: String) : SyncResult

        data class Done(
            val added: Int,
            val updated: Int,
            val numbersLearned: Int,
            val skipped: Int,
        ) : SyncResult {
            val total: Int get() = added + updated
        }
    }

    /** One contact, collapsed from however many rows the provider returned for it. */
    private data class Contact(
        val lookupKey: String,
        val name: String,
        /** Every number on the contact, in provider order; the first is treated as primary. */
        val numbers: List<String>,
    )

    fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Imports every contact that has a phone number.
     *
     * Idempotent on the contact's lookup key, so running it again after adding a contact
     * adds one person rather than duplicating the other four hundred. A contact whose name
     * has since changed is updated in place — renaming someone in the phonebook should not
     * produce a second person with a year of separate history.
     */
    suspend fun sync(): SyncResult = withContext(io) {
        if (!hasPermission()) return@withContext SyncResult.PermissionDenied

        val contacts = try {
            readContacts(context.contentResolver)
        } catch (e: SecurityException) {
            // The permission can be revoked while this is running; Android kills the app
            // process for most revocations, but not all, and the provider throws here.
            return@withContext SyncResult.Failed(e.message ?: "contacts permission revoked")
        }

        var added = 0
        var updated = 0
        var numbers = 0
        var skipped = 0

        // The cursor is fully drained before any writing starts. Holding a write transaction
        // open while paging a ContentProvider would keep the database locked for the whole
        // read — during which the capture receiver, which has no UI to wait in, would block.
        transactions.inTransaction {
            for (contact in contacts) {
                when (upsert(contact)) {
                    Upsert.ADDED -> added++
                    Upsert.UPDATED -> updated++
                    Upsert.SKIPPED -> skipped++
                }
                numbers += contact.numbers.size
            }
        }

        SyncResult.Done(added = added, updated = updated, numbersLearned = numbers, skipped = skipped)
    }

    /**
     * Imports a single contact, for the picker.
     *
     * @return the person id, or null when the contact has no usable name
     */
    suspend fun importContact(lookupKey: String): Long? = withContext(io) {
        if (!hasPermission()) return@withContext null
        val contact = try {
            readContacts(context.contentResolver, lookupKey).firstOrNull()
        } catch (e: SecurityException) {
            null
        } ?: return@withContext null

        transactions.inTransaction {
            upsert(contact)
            people.findByContactKey(contact.lookupKey)?.id
        }
    }

    private enum class Upsert { ADDED, UPDATED, SKIPPED }

    /**
     * Writes one contact, and learns every one of its numbers as an alias.
     *
     * All the numbers, not just the primary one, because a friend messaging from their
     * second SIM is the same friend — and a bank SMS quotes whichever number the payment
     * actually used. The name is learned too, since IMPS and NEFT alerts carry a name and no
     * number at all.
     */
    private suspend fun upsert(contact: Contact): Upsert {
        val existingByKey = people.findByContactKey(contact.lookupKey)
        val primary = contact.numbers.firstOrNull()

        // A contact may already exist as a person the user typed in by hand before syncing.
        // Linking to that row rather than inserting a second one is what stops the ledger
        // from splitting one friend's dues across two entries.
        val existing = existingByKey ?: primary?.let { personForNumber(it) }

        val personId = when {
            existing == null -> {
                people.insert(
                    PersonEntity(
                        name = contact.name,
                        phone = primary,
                        contactLookupKey = contact.lookupKey,
                        createdAt = now(),
                    ),
                )
            }

            else -> {
                val merged = existing.copy(
                    // The phonebook wins on the name: the user just renamed them there, and
                    // this sync is how that reaches the app.
                    name = contact.name,
                    phone = existing.phone ?: primary,
                    contactLookupKey = contact.lookupKey,
                )
                if (merged != existing) people.update(merged)
                existing.id
            }
        }

        master.learnAlias(personId, contact.name, AliasKind.SMS_NAME, isAutoLearned = false)
        for (number in contact.numbers) {
            master.learnAlias(personId, number, AliasKind.PHONE, isAutoLearned = false)
        }

        return if (existing == null) Upsert.ADDED else Upsert.UPDATED
    }

    /** Finds a person already known by this number, through the alias table. */
    private suspend fun personForNumber(number: String): PersonEntity? {
        val normalized = TextNormalizer.normalizePhone(number)
        if (normalized.length < MIN_PHONE_DIGITS) return null
        val alias = aliases.findByNormalized(normalized) ?: return null
        return people.findById(alias.personId)
    }

    /**
     * Reads the contacts provider, collapsing the one-row-per-number result into one entry
     * per contact.
     *
     * The query goes against `CommonDataKinds.Phone` rather than `Contacts`, which means
     * contacts with no number never appear — exactly the ones this app cannot use, since a
     * name with no number can never be matched against a payment.
     */
    private fun readContacts(resolver: ContentResolver, lookupKey: String? = null): List<Contact> {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
        )

        val selection = lookupKey?.let { "${ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY} = ?" }
        val args = lookupKey?.let { arrayOf(it) }

        val cursor: Cursor = resolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            selection,
            args,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} COLLATE NOCASE ASC",
        ) ?: return emptyList()

        // LinkedHashMap so the provider's alphabetical ordering survives into the insert
        // order, which is what makes a freshly synced People list read sensibly.
        val byKey = LinkedHashMap<String, Contact>()

        cursor.use {
            val keyIndex = it.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.LOOKUP_KEY)
            val nameIndex =
                it.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
            val numberIndex = it.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)

            while (it.moveToNext()) {
                val key = it.getString(keyIndex) ?: continue
                val name = it.getString(nameIndex)?.trim().orEmpty()
                val number = it.getString(numberIndex)?.trim().orEmpty()

                if (!isUsableName(name)) continue
                if (TextNormalizer.normalizePhone(number).length < MIN_PHONE_DIGITS) continue

                val current = byKey[key]
                byKey[key] = when (current) {
                    null -> Contact(key, name, listOf(number))
                    else -> current.copy(
                        numbers = if (number in current.numbers) {
                            current.numbers
                        } else {
                            current.numbers + number
                        },
                    )
                }
            }
        }

        return byKey.values.toList()
    }

    /**
     * Rejects names that would be useless or actively harmful as aliases.
     *
     * A contact saved as just a phone number, or as a single letter, produces an alias that
     * either matches nothing or matches far too much — and an alias of "A" would attach that
     * contact to any counterparty the parser reduced to a single letter.
     */
    private fun isUsableName(name: String): Boolean {
        if (name.length < MIN_NAME_LENGTH) return false
        // A name that is entirely digits and punctuation is a phone number in the name field.
        return name.any { it.isLetter() }
    }

    private companion object {
        /**
         * Ten is the length of an Indian mobile number, and the whole of what
         * [TextNormalizer.normalizePhone] keeps. Anything shorter is a landline extension or
         * a short code, neither of which appears as a payment counterparty.
         */
        const val MIN_PHONE_DIGITS = 10
        const val MIN_NAME_LENGTH = 2
    }
}
