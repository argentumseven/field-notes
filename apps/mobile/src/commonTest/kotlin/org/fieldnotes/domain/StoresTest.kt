package org.fieldnotes.domain

import kotlin.test.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*

/** One household list decides how a store is spelled, also while offline. */
class StoresTest {
    private val costco=HouseholdStore("s1","Costco",listOf("Price Club"),4)
    private val aldi=HouseholdStore("s2","Aldi",revision=2)
    private fun item(id:String,store:String)=Record(id,"task",1,obj("title" to id.j(),"project_id" to "groceries".j(),"store" to store.j()))
    private fun command(action:String,target:String,vararg data:Pair<String,JsonElement>)=Command("op-$action-$target","epoch",1,action,target,null,obj(*data))

    @Test fun caseSpacingAndPunctuationNeverMakeAnotherStore() {
        for(name in listOf("Trader Joe's","trader joes"," TRADER  JOE’S ","Trader-Joes"))assertEquals("traderjoes",storeKey(name))
        assertEquals("★",storeKey(" ★ "));assertEquals("Whole Foods",tidyStoreName(" Whole\n Foods\t"))
        assertEquals(costco,findStore(listOf(aldi,costco),"  COSTCO "))
        assertEquals(costco,findStore(listOf(aldi,costco),"price club"));assertNull(findStore(listOf(costco),"  "))
    }
    @Test fun aLikelyMisspellingIsOfferedButAnotherShopIsNot() {
        val stores=listOf(costco,aldi)
        for(slip in listOf("Cosctco","Costo","Cotsco"))assertEquals(costco,similarStore(stores,slip),slip)
        for(other in listOf("Costco","Lidl","Aldi 2","Al","Market"))assertNull(similarStore(stores,other),other)
    }
    @Test fun queuedStoreEditsAndNewNamesShowBeforeTheyAreSent() {
        val rows=listOf(item("milk","costco"),item("bread","corner shop"),item("eggs","Corner Shop"),item("rice","aldi"))
        val cache=Cache(snapshot=Snapshot(1,"epoch",1,1,rows,Actor("owner","Owner","owner","s"),stores=listOf(costco,aldi)),
            outbox=listOf(command("store.create","s3","name" to "Lidl".j()),command("store.create","s4","name" to "ALDI".j()),
                command("store.rename","s1","name" to "Costco Wholesale".j()),command("store.merge","s2","into" to "s3".j())).map{Pending(it)})
        val stores=householdStores(cache)
        assertEquals(listOf("Corner Shop","Costco Wholesale","Lidl"),stores.map{it.name})
        assertEquals("",stores.first().id)
        val names=StoreNames(stores)
        assertEquals(listOf("Costco Wholesale","Corner Shop","Corner Shop","Lidl").map{listOf(it)},rows.map(names::of))
        assertEquals("Costco Wholesale",names.shown("PRICE CLUB"));assertEquals("",names.shown(""))
        // Store edits are not records and never appear among them.
        assertEquals(rows.map{it.id}.toSet(),projectRecords(cache).map{it.record.id}.toSet())
        assertEquals(listOf(costco,aldi),applyStoreCommand(listOf(costco,aldi),command("store.rename","s2","name" to "costco".j())))
        assertEquals(listOf(costco),applyStoreCommand(listOf(costco,aldi),command("store.delete","s2")))
    }

    @Test fun deletingAStoreKeepsItsItemsWithoutOneAndQueuedEditsStay() {
        val rows=listOf(item("milk","PRICE CLUB"),item("rice","Aldi"))
        val cache=Cache(snapshot=Snapshot(1,"epoch",1,1,rows,Actor("owner","Owner","owner","s"),stores=listOf(costco,aldi)),
            outbox=listOf(command("task.complete","milk"),command("store.delete","s1")).map{Pending(it)})
        val shown=projectRecords(cache).associate{it.record.id to it.record.data}
        assertEquals("",shown.getValue("milk").text("store"));assertEquals("done",shown.getValue("milk").text("status"))
        assertEquals("Aldi",shown.getValue("rice").text("store"))
        assertEquals(listOf("Aldi"),householdStores(cache).map{it.name})
    }

    @Test fun anItemCountsAtEveryStoreAndLosesOnlyTheDeletedOne() {
        val milk=item("milk","Costco").let{it.copy(data=withItemStores(it.data,listOf("Costco","aldi","Corner shop")))}
        assertEquals("Costco",milk.data.text("store"));assertEquals(listOf("Costco","aldi","Corner shop"),itemStores(milk.data))
        assertEquals(listOf("Aldi"),itemStores(item("rice","Aldi").data));assertEquals(emptyList(),itemStores(item("x","").data))
        val snapshot=Snapshot(1,"epoch",1,1,listOf(milk),Actor("owner","Owner","owner","s"),stores=listOf(costco,aldi))
        assertEquals(listOf("Aldi","Corner shop","Costco"),householdStores(Cache(snapshot=snapshot)).map{it.name})
        assertEquals(listOf("Costco","Aldi","Corner shop"),StoreNames(listOf(costco,aldi)).of(milk))
        // Names that became one store show once.
        assertEquals(listOf("Costco"),StoreNames(listOf(costco)).of(milk.copy(data=withItemStores(milk.data,listOf("Price Club","costco")))))
        val deleted=projectRecords(Cache(snapshot=snapshot,outbox=listOf(Pending(command("store.delete","s1"))))).single().record.data
        assertEquals(listOf("aldi","Corner shop"),itemStores(deleted));assertEquals("aldi",deleted.text("store"))
        val single=projectRecords(Cache(snapshot=snapshot,outbox=listOf(Pending(command("task.update","milk","store" to "Lidl".j()))))).single().record.data
        assertEquals(listOf("Lidl"),itemStores(single))
    }
    @Test fun severalStoresWaitForAServerThatKeepsThem()=runTest {
        var next=0;val home=Home(seed().snapshot!!){saved(null)}.apply{offline=false}
        val vault=Memory(seed(setOf(STORES_FEATURE,"household-planner-v3")));val model=Workspace(home,vault,{"id-${next++}"},backgroundScope,{1_010});model.initialize()
        model.enqueue("task.create","milk",obj("title" to "Milk".j(),"store" to "Costco".j(),"stores" to JsonArray(listOf("Costco".j(),"Aldi".j()))),null);model.sync()
        assertEquals(emptyList(),home.sent);val kept=vault.value.conflicts.single()
        assertContains(kept.reason,"several stores");assertEquals(listOf("Costco","Aldi"),itemStores(kept.command.data))
    }

    private class Memory(var value:Cache):Vault {
        override suspend fun load()=value
        override suspend fun save(cache:Cache){value=WireJson.decodeFromString(WireJson.encodeToString(Cache.serializer(),cache))}
        override suspend fun clearImages(){}
    }
    private inner class Home(var snapshot:Snapshot,val answer:(Command)->JsonObject):Transport {
        val sent=mutableListOf<Command>();var offline=true
        override suspend fun keys()=error("Existing keys are kept")
        override suspend fun configure(configuration:JsonObject){}
        override suspend fun stop(){}
        override suspend fun exchange(path:String,token:String?,body:JsonObject?,serverKey:String?):Reply {
            if(offline)throw UnreachableException("Home did not answer.")
            return Reply(200,when(path) {
                "/api/snapshot"->WireJson.encodeToJsonElement(snapshot).toString()
                "/api/people"->"""{"people":[],"revision":0}"""
                "/api/commands"->{val c=WireJson.decodeFromJsonElement<Command>(body!!);sent+=c;answer(c).toString()}
                else->error("Unexpected $path")
            })
        }
    }
    private fun seed(features:Set<String> = setOf(STORES_FEATURE))=Cache(keys=obj("private_key" to "synthetic".j()),config=obj("server_key" to "synthetic".j()),token="synthetic",
        snapshot=Snapshot(1,"epoch",1,1,emptyList(),Actor("owner","Owner","owner","s"),stores=listOf(costco,aldi)),
        compatibility=ServerCompatibility(version="fixture",features=features,checkedAt=1_000))
    private fun saved(store:HouseholdStore?)=obj("store" to (store?.let{WireJson.encodeToJsonElement(it)} ?: JsonNull),"sequence" to 2.j(),"operation_id" to "op".j())

    @Test fun offlineEditsReplayInOrderAgainstTheStoreTheServerAnswersWith()=runTest {
        var next=0
        // Someone else added Lidl meanwhile, so the server answers with their store.
        val home=Home(seed().snapshot!!) {c->when(c.action) {
            "store.create"->saved(HouseholdStore("theirs","Lidl",revision=7))
            "store.rename"->saved(HouseholdStore("theirs","Lidl City",listOf("Lidl"),8))
            "store.merge"->saved(HouseholdStore("theirs","Lidl City",listOf("Lidl","Aldi"),9))
            else->saved(null)
        }}
        val vault=Memory(seed());val model=Workspace(home,vault,{"id-${next++}"},backgroundScope,{1_010});model.initialize()
        model.enqueue("store.create","mine",obj("name" to "Lidl".j()),null)
        model.enqueue("store.rename","mine",obj("name" to "Lidl City".j()),0)
        model.enqueue("store.merge","s2",obj("into" to "mine".j()),aldi.revision)
        model.enqueue("store.delete","s1",obj(),costco.revision)
        model.sync()
        assertEquals(4,vault.value.outbox.size);assertEquals(listOf("Lidl City"),householdStores(vault.value).map{it.name})
        home.offline=false;home.snapshot=home.snapshot.copy(stores=listOf(HouseholdStore("theirs","Lidl City",listOf("Lidl","Aldi"),9)))
        model.sync()
        assertEquals(emptyList(),vault.value.outbox);assertEquals(emptyList(),vault.value.conflicts)
        assertEquals(listOf("mine","theirs","s2","s1"),home.sent.map{it.target})
        assertEquals(listOf(null,7L,2L,4L),home.sent.map{it.expected_revision})
        assertEquals("theirs",home.sent[2].data.text("into"))
        assertEquals(listOf("Lidl City"),vault.value.snapshot!!.stores.map{it.name})
    }
    @Test fun anOlderServerKeepsTheQueuedEditForReviewAndItCanBeReapplied()=runTest {
        var next=0
        val home=Home(seed().snapshot!!){saved(costco.copy(name="Costco Wholesale",revision=5))}.apply{offline=false}
        val vault=Memory(seed(emptySet()));val model=Workspace(home,vault,{"id-${next++}"},backgroundScope,{1_010});model.initialize()
        model.enqueue("store.rename","s1",obj("name" to "Costco Wholesale".j()),costco.revision);model.sync()
        assertEquals(emptyList(),home.sent);assertContains(vault.value.conflicts.single().reason,"updated server")
        model.resolve(vault.value.conflicts.single().command.operation_id,true)
        assertEquals(emptyList(),vault.value.conflicts);assertEquals(4L,vault.value.outbox.single().command.expected_revision)
    }
}
