package com.azizjon.notes.people.checkin

import com.azizjon.notes.people.checkin.CheckinEntity.Companion.SOURCE_CONTACTS
import com.azizjon.notes.people.checkin.CheckinEntity.Companion.STATUS_DONE
import com.azizjon.notes.people.checkin.CheckinEntity.Companion.STATUS_LATER
import com.azizjon.notes.people.checkin.CheckinEntity.Companion.STATUS_NEVER
import com.azizjon.notes.people.checkin.CheckinEntity.Companion.STATUS_OPEN
import com.azizjon.notes.people.data.AffiliationEntity
import com.azizjon.notes.people.data.NeedEntity
import com.azizjon.notes.people.data.NetworkSnapshot
import com.azizjon.notes.people.data.PersonEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckinRulesTest {
    private val day = 24 * 60 * 60 * 1000L
    private val now = 1_000 * day

    @Test
    fun someoneNewInTheAddressBookAndAChatIsOneQuestion() {
        val list = CheckinRules.build(
            rows = listOf(
                contact("c1", "Ana Lee", seen = now - 2 * day),
                chat(ChatSources.KAKAOTALK, "ana lee 🙂", seen = now - day),
            ),
            snapshot = NetworkSnapshot(),
            now = now,
        )

        val item = list.newPeople.single()
        assertEquals("ana lee 🙂", item.name)
        assertEquals(listOf(ChatSources.KAKAOTALK, SOURCE_CONTACTS), item.sources)
        assertEquals(2, item.refs.size)
    }

    @Test
    fun someoneAlreadyInTheNetworkIsNotNew() {
        val list = CheckinRules.build(
            rows = listOf(contact("c1", "Lee Ana")),
            snapshot = NetworkSnapshot(people = listOf(person(1, "Ana Lee"))),
            now = now,
        )

        assertTrue(list.newPeople.isEmpty())
        assertEquals(0, list.count)
    }

    @Test
    fun chatsWithSavedPeopleAndOldRecordsAreNotAskedAbout() {
        // Until 2.9 these were "Talked to recently" and "Still true?"; the user had both taken out.
        val ana = person(1, "Ana Lee")
        val oldNeed = need(1, 1, confirmed = now - 300 * day)
        val oldJob = AffiliationEntity(id = 3, personId = 1, organization = "Lumen Labs", role = "Designer", lastConfirmedAt = now - 400 * day, createdAt = 0)
        val rows = listOf(chat(ChatSources.TELEGRAM, "Ana Lee", seen = now - day))

        val list = CheckinRules.build(rows, NetworkSnapshot(people = listOf(ana), needs = listOf(oldNeed), affiliations = listOf(oldJob)), now)

        assertEquals(0, list.count)
    }

    @Test
    fun answersSettleANewPerson() {
        fun newPeople(status: String, at: Long) =
            CheckinRules.build(listOf(contact("c1", "Ana Lee", status = status, statusAt = at)), NetworkSnapshot(), now).newPeople

        assertTrue(newPeople(STATUS_NEVER, now - 400 * day).isEmpty())
        assertTrue(newPeople(STATUS_DONE, now - 400 * day).isEmpty())
        assertTrue(newPeople(STATUS_LATER, now - day).isEmpty())
        assertEquals(1, newPeople(STATUS_LATER, now - CheckinRules.LATER_PEOPLE).size)
    }

    @Test
    fun ambiguousArchivedOrSelfMatchesAreNotAskedAbout() {
        val rows = listOf(chat(ChatSources.TELEGRAM, "Ana Lee", seen = now - day))

        val twoAnas = NetworkSnapshot(people = listOf(person(1, "Ana Lee"), person(2, "Ana Lee")))
        val archived = NetworkSnapshot(people = listOf(person(1, "Ana Lee", archived = true)))
        val self = NetworkSnapshot(people = listOf(person(1, "Ana Lee", self = true)))

        listOf(twoAnas, archived, self).forEach { snapshot ->
            assertTrue(CheckinRules.build(rows, snapshot, now).newPeople.isEmpty())
        }
    }

    @Test
    fun someoneSavedUnderAnotherNameIsNotNew() {
        val minsu = person(1, "Minsu Kim", aliases = "Minsu (Lumen CTO)")
        val rows = listOf(
            contact("c1", "Minsu (Lumen CTO)"),
            chat(ChatSources.KAKAOTALK, "Minsu (Lumen CTO)", seen = now - day),
        )

        assertTrue(CheckinRules.build(rows, NetworkSnapshot(people = listOf(minsu)), now).newPeople.isEmpty())
    }

    @Test
    fun oneBracketDoesNotStandForAnother() {
        val minsu = person(1, "Minsu Kim", aliases = "Minsu (Lumen CTO)")

        val list = CheckinRules.build(
            rows = listOf(contact("c1", "Minsu (Lumen CTO)"), contact("c2", "Minsu (Gym)")),
            snapshot = NetworkSnapshot(people = listOf(minsu)),
            now = now,
        )

        val gym = list.newPeople.single()
        assertEquals("Minsu (Gym)", gym.name)
        assertEquals(listOf(CheckinEntity.contactRef("c2")), gym.refs)
        // Still worth a hint: it may be the same Minsu after all.
        assertEquals(listOf(1L), gym.maybe.map { it.id })
    }

    @Test
    fun renamingSomeoneKeepsTheirChatsOffNewPeople() {
        // Saved as "Jordan", then renamed, which keeps "Jordan" as a former name.
        val jordan = person(1, "Jordan Kim", aliases = "Jordan", formerAliases = "Jordan")
        val rows = listOf(
            chat(ChatSources.TELEGRAM, "Jordan (Climate meetup)", seen = now - day),
            chat(ChatSources.KAKAOTALK, "Jordan Kim", seen = now - 2 * day),
        )

        assertTrue(CheckinRules.build(rows, NetworkSnapshot(people = listOf(jordan)), now).newPeople.isEmpty())
    }

    @Test
    fun aNewNameCloseToASavedOneSuggestsThem() {
        val list = CheckinRules.build(
            rows = listOf(contact("c1", "Minsu (Lumen CTO)"), contact("c2", "Cai Wen")),
            snapshot = NetworkSnapshot(people = listOf(person(1, "Minsu Kim"), person(2, "Ana Lee"))),
            now = now,
        )

        assertEquals(listOf(1L), list.newPeople.single { it.name == "Minsu (Lumen CTO)" }.maybe.map { it.id })
        assertTrue(list.newPeople.single { it.name == "Cai Wen" }.maybe.isEmpty())
    }

    @Test
    fun someoneAddedRecentlyWithoutWorkOrStudyIsAskedAbout() {
        val recent = person(1, "Ana Lee", createdAt = now - 3 * day)
        val placed = person(2, "Ben Ortiz", createdAt = now - 3 * day)
        val longAgo = person(3, "Cai Wen", createdAt = now - 90 * day)
        val school = AffiliationEntity(id = 1, personId = 2, organization = "Hanyang University", lastConfirmedAt = now, createdAt = now, kind = AffiliationEntity.KIND_EDUCATION)

        val list = CheckinRules.build(emptyList(), NetworkSnapshot(people = listOf(recent, placed, longAgo), affiliations = listOf(school)), now)

        assertEquals(listOf(1L), list.missingInfo.map { it.person.id })
    }

    @Test
    fun laterAndNeverQuietAMissingDetail() {
        val snapshot = NetworkSnapshot(people = listOf(person(1, "Ana Lee", createdAt = now - 3 * day)))
        fun missing(status: String, at: Long) =
            CheckinRules.build(listOf(record(CheckinEntity.basicsRef(1), status, at)), snapshot, now).missingInfo

        assertTrue(missing(STATUS_LATER, now - day).isEmpty())
        assertTrue(missing(STATUS_NEVER, now - day).isEmpty())
        assertEquals(1, CheckinRules.build(emptyList(), snapshot, now).missingInfo.size)
    }

    @Test
    fun missingDetailsComeAFewAtATimeOldestFirst() {
        val people = (1..7).map { i -> person(i.toLong(), "Person $i", createdAt = now - (20 - i) * day) }

        val list = CheckinRules.build(emptyList(), NetworkSnapshot(people = people), now)

        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), list.missingInfo.map { it.person.id })
    }

    private fun contact(key: String, name: String, seen: Long = now, status: String = STATUS_OPEN, statusAt: Long = seen) =
        CheckinEntity(CheckinEntity.contactRef(key), SOURCE_CONTACTS, name, seen, seen, status, statusAt)

    private fun chat(source: String, name: String, seen: Long = now, status: String = STATUS_OPEN, statusAt: Long = seen) =
        CheckinEntity(CheckinEntity.chatRef(source, NameKey.exact(name)), source, name, seen, seen, status, statusAt)

    private fun record(ref: String, status: String, at: Long) =
        CheckinEntity(ref, CheckinEntity.SOURCE_RECORDS, "", at, at, status, at)

    private fun person(
        id: Long,
        name: String,
        archived: Boolean = false,
        self: Boolean = false,
        createdAt: Long = 0,
        aliases: String = "",
        formerAliases: String = "",
    ) = PersonEntity(
        id = id, name = name, archived = archived, isSelf = self, createdAt = createdAt, updatedAt = createdAt,
        aliases = aliases, formerAliases = formerAliases,
    )

    private fun need(id: Long, personId: Long, confirmed: Long, status: String = NeedEntity.STATUS_ACTIVE) =
        NeedEntity(id = id, personId = personId, text = "Synthetic need $id", status = status, lastConfirmedAt = confirmed, createdAt = 0)
}
