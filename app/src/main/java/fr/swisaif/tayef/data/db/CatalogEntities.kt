package fr.swisaif.tayef.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Catégorie d'une section (LIVE, MOVIE ou SERIES) d'une source. Remplacées en bloc, dans une transaction, à chaque
 * actualisation réussie. [position] conserve l'ordre du serveur.
 */
@Entity(tableName = "category", primaryKeys = ["sourceId", "type", "id"])
data class CategoryEntity(
    val sourceId: String,
    val type: String,
    val id: String,
    val name: String,
    val parentId: String?,
    val position: Int,
)

/**
 * Chaîne, film ou série du catalogue (métadonnées seulement : aucune URL de flux, aucun identifiant de connexion, aucune
 * donnée utilisateur : favoris et progression vivent dans leurs propres stockages). Identité : source + type + identifiant
 * serveur.
 *
 * - [normTitle] : titre normalisé (casse, accents, harakat, tatweel…) pour la recherche ; le titre d'affichage n'est
 *   jamais modifié. Indexé en texte intégral par [ItemFtsEntity].
 * - [position] : ordre de la source (unique par source et type : départage stable des tris).
 * - [generation] : numéro de la dernière actualisation qui a **modifié** la ligne. Une actualisation n'écrit que les
 *   lignes nouvelles ou changées (ticket #60 : une ligne identique, et donc son index plein texte, n'est jamais
 *   réécrite), puis supprime en une transaction les éléments qu'elle n'a pas vus (retirés de la source) : l'ancien
 *   contenu reste lisible pendant toute l'actualisation, et un échec ne le détruit jamais.
 * - [ratingScore] : note numérique de [rating] (règle de `CategoryCover.ratingScore` : virgule décimale, premier nombre,
 *   0 si absente ou non exploitable), calculée à l'écriture pour que « Les mieux notés » soit servi par un index (#78).
 * - [variantKey], [isPrimary], [variantCount] (LIVE) : variantes d'une même chaîne (« X », « X HD », « X FHD ») d'une même
 *   catégorie. Seule l'entrée principale (la première de l'ordre de la source) est [isPrimary] ; les autres restent en
 *   base, accessibles par [CatalogDao.variants]. Aucune chaîne n'est supprimée.
 *
 * Index (sens explicite pour servir `ORDER BY addedAt DESC, position ASC` sans tri complet) :
 * - section entière, ajouts récents ;
 * - catégorie, ajouts récents ;
 * - titre normalisé (égalité et préfixe) ;
 * - variantes d'une chaîne ;
 * - ordre de la source (Live, option « ordre de la source ») et note décroissante (« Les mieux notés »), ticket #78.
 */
@Entity(
    tableName = "item",
    primaryKeys = ["sourceId", "type", "id"],
    indices = [
        Index(
            value = ["sourceId", "type", "addedAt", "position"],
            orders = [Index.Order.ASC, Index.Order.ASC, Index.Order.DESC, Index.Order.ASC],
        ),
        Index(
            value = ["sourceId", "type", "categoryId", "addedAt", "position"],
            orders = [Index.Order.ASC, Index.Order.ASC, Index.Order.ASC, Index.Order.DESC, Index.Order.ASC],
        ),
        Index(value = ["sourceId", "type", "normTitle"]),
        Index(value = ["sourceId", "type", "variantKey"]),
        Index(value = ["sourceId", "type", "position"]),
        Index(
            value = ["sourceId", "type", "ratingScore", "addedAt", "position"],
            orders = [Index.Order.ASC, Index.Order.ASC, Index.Order.DESC, Index.Order.DESC, Index.Order.ASC],
        ),
    ],
)
data class ItemEntity(
    val sourceId: String,
    val type: String,
    val id: String,
    val categoryId: String?,
    val title: String,
    val normTitle: String,
    val image: String?,
    val rating: String?,
    val extension: String?,
    val num: String?,
    val addedAt: Long?,
    val position: Int,
    val generation: Long,
    val variantKey: String? = null,
    @ColumnInfo(defaultValue = "1") val isPrimary: Boolean = true,
    @ColumnInfo(defaultValue = "1") val variantCount: Int = 1,
    @ColumnInfo(defaultValue = "0") val ratingScore: Double = 0.0,
    /** Langue reconnue à l'écriture (`ContentLanguage`, ticket #108) : `fr`, `en`, `ar`, `de`… ; `null` si inconnue. */
    val language: String? = null,
    /** LIVE : jours de rattrapage annoncés par le serveur (ticket #87), `null` sans. */
    val archiveDays: Int? = null,
    /** LIVE : identifiant de la chaîne dans le guide des programmes du serveur (ticket #87). */
    val epgChannelId: String? = null,
)

/**
 * Index plein texte (FTS4, contenu externe : le texte n'est pas dupliqué) du titre normalisé des éléments. Room maintient
 * l'index par déclencheurs à chaque insertion, mise à jour ou suppression d'un [ItemEntity] (`docid` = `rowid` de
 * l'élément). Tokenisation `unicode61` : lettres arabes et latines, chiffres ; le texte est déjà normalisé.
 */
@Fts4(contentEntity = ItemEntity::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "item_fts")
data class ItemFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long,
    val normTitle: String,
)

/** État de la dernière actualisation complète d'une section : absent tant qu'aucune n'a abouti. */
@Entity(tableName = "sync_state", primaryKeys = ["sourceId", "type"])
data class SyncStateEntity(
    val sourceId: String,
    val type: String,
    val generation: Long,
    val fetchedAtMs: Long,
    val itemCount: Int,
    /**
     * Version des règles des colonnes calculées ([DerivedColumns.RULES_VERSION]) avec laquelle cette actualisation a été
     * validée (ticket #132) ; 0 = inconnue (base antérieure) : la suivante recalcule tout.
     */
    @ColumnInfo(defaultValue = "0") val rulesVersion: Int = 0,
)

/** Nombre d'éléments par catégorie (cartes de catégories). */
data class CategoryCount(val categoryId: String?, val n: Int)

