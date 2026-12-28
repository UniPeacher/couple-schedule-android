package com.unipeacher.schedule.local.sync

import com.google.gson.annotations.SerializedName

data class SyncOpEnvelope(
    @SerializedName("seq") val seq: Long = 0L,
    @SerializedName("op_id") val opId: String,
    @SerializedName("client_id") val clientId: String,
    @SerializedName("table_name") val tableName: String,
    @SerializedName("record_id") val recordId: String,
    @SerializedName("updated_at") val updatedAt: Long,
    @SerializedName("deleted") val deleted: Boolean = false,
    @SerializedName("nonce") val nonce: String,
    @SerializedName("ciphertext") val ciphertext: String,
    @SerializedName("created_at") val createdAt: Long = 0L
)

data class PushRequest(
    @SerializedName("client_id") val clientId: String,
    @SerializedName("ops") val ops: List<SyncOpEnvelope>
)

data class OpAck(
    @SerializedName("op_id") val opId: String,
    @SerializedName("seq") val seq: Long,
    @SerializedName("duplicate") val duplicate: Boolean = false
)

data class PushResponse(
    @SerializedName("ok") val ok: Boolean = true,
    @SerializedName("acks") val acks: List<OpAck> = emptyList(),
    @SerializedName(value = "last_seq", alternate = ["latest_seq"]) val latestSeq: Long = 0L
)

data class PullResponse(
    @SerializedName("ok") val ok: Boolean = true,
    @SerializedName("ops") val ops: List<SyncOpEnvelope> = emptyList(),
    @SerializedName(value = "last_seq", alternate = ["latest_seq"]) val latestSeq: Long = 0L,
    @SerializedName("has_more") val hasMore: Boolean = false
)

data class SpaceCreateRequest(
    @SerializedName("space_id") val spaceId: String? = null,
    @SerializedName("token_hash") val tokenHash: String
)

data class SpaceCreateResponse(
    @SerializedName("ok") val ok: Boolean = true,
    @SerializedName("space_id") val spaceId: String,
    @SerializedName("created_at") val createdAt: Long = 0L,
    @SerializedName(value = "last_seq", alternate = ["latest_seq"]) val latestSeq: Long = 0L
)

data class SpaceInfo(
    @SerializedName("space_id") val spaceId: String,
    @SerializedName("op_count") val opCount: Long = 0L,
    @SerializedName(value = "last_seq", alternate = ["latest_seq"]) val latestSeq: Long = 0L,
    @SerializedName("media_count") val mediaCount: Long = 0L,
    @SerializedName("media_bytes") val mediaBytes: Long = 0L,
    @SerializedName("created_at") val createdAt: Long = 0L
)

data class WsIncoming(
    @SerializedName("type") val type: String = "",
    @SerializedName("op") val op: SyncOpEnvelope? = null,
    @SerializedName("ops") val ops: List<SyncOpEnvelope>? = null,
    @SerializedName(value = "last_seq", alternate = ["latest_seq"]) val latestSeq: Long? = null,
    @SerializedName("has_more") val hasMore: Boolean? = null,
    @SerializedName("message") val message: String? = null
)
