package app.phonedive

/** A conservative local ledger: uncertain matches stay visible and uncounted until reviewed by the owner. */
internal enum class SanaMoneyOutcome { RECORDED, REVIEW, DUPLICATE, FAILED }
internal data class SanaAdmission(val outcome:SanaMoneyOutcome,val row:SanaEntry?=null)

internal object SanaReconcile {
    private const val MATCH_MS=10*60*1000L
    private fun near(a:Long,b:Long)=kotlin.math.abs(a-b)<=MATCH_MS

    fun candidates(rows:List<SanaEntry>,entry:SanaEntry):List<SanaEntry> = rows.filter{other->
        other.id!=entry.id && other.money() && !other.review && other.kind==entry.kind && other.fils==entry.fils &&
            (other.eventIds.any{it in entry.eventIds} ||
                (near(other.at,entry.at) && (
                    // A bank alert may be the receipt for one manually reported operation.
                    other.source.isBlank()!=entry.source.isBlank() ||
                    // Identical notification contents with different occurrence identities may be separate operations.
                    other.source.isNotBlank() && other.source==entry.source
                )))
    }.sortedBy{ kotlin.math.abs(it.at-entry.at) }

    fun admit(rows:List<SanaEntry>,entry:SanaEntry,matchPool:List<SanaEntry> = rows):SanaAdmission{
        if(!entry.money()||!entry.valid()||rows.any{it.id==entry.id})return SanaAdmission(SanaMoneyOutcome.FAILED)
        val known=rows.flatMap{it.eventIds}.toSet()
        if(entry.eventIds.isNotEmpty()&&entry.eventIds.all{it in known})
            return SanaAdmission(SanaMoneyOutcome.DUPLICATE)
        val pending=entry.review||entry.eventIds.any{it in known}||candidates(matchPool,entry).isNotEmpty()
        return SanaAdmission(if(pending)SanaMoneyOutcome.REVIEW else SanaMoneyOutcome.RECORDED,entry.copy(review=pending))
    }

    /** After explicit review, either count as a separate operation or combine two matching records.
     * Keep the user's label and every hashed bank event identity, so an exact replay is still suppressed.
     */
    fun resolve(rows:List<SanaEntry>,reviewId:String,matchId:String?):List<SanaEntry>?{
        val pending=rows.singleOrNull{it.id==reviewId&&it.money()&&it.review}?:return null
        if(matchId==null){
            // An exact overlapping event cannot be counted as a separate operation.
            val used=rows.filter{it.id!=reviewId}.flatMap{it.eventIds}.toSet()
            if(pending.eventIds.any{it in used})return null
            return rows.map{if(it.id==reviewId)it.copy(review=false)else it}
        }
        val target=candidates(rows,pending).singleOrNull{it.id==matchId}?:return null
        val ids=(target.eventIds+pending.eventIds).distinct()
        if(ids.size>64)return null
        // An existing human note must win over a generic automatic alert label.
        val note=if(target.source.isNotBlank()&&pending.source.isBlank())pending else target
        val generic=setOf("إيداع من إشعار","خصم من إشعار")
        val other=if(note.id==target.id)pending else target
        val notes=listOf(note.text,other.title.takeIf{it!=note.title&&it !in generic}.orEmpty(),other.text)
            .filter{it.isNotBlank()}.distinct().joinToString("\n")
        // Do not silently lose lengthy notes when merging.
        if(notes.length>12_000)return null
        val merged=target.copy(
            title=note.title, text=notes, source=target.source.ifBlank{pending.source},
            eventIds=ids, review=false
        )
        if(!merged.valid())return null
        return rows.filterNot{it.id==pending.id}.map{if(it.id==target.id)merged else it}
    }
}
