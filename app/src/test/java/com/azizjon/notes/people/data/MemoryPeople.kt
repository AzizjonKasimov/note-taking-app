package com.azizjon.notes.people.data

/** An assistant store over empty records in memory, and the records, for seeding. */
fun memoryPeople(): Pair<AssistantStore, MemoryNetworkDao> {
    val dao = MemoryNetworkDao()
    return AssistantStore(dao, MemoryTransactions(dao)) to dao
}
