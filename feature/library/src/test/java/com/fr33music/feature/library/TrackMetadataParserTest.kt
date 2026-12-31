package com.fr33music.feature.library

import org.junit.Assert.assertEquals
import org.junit.Test

class TrackMetadataParserTest {

    @Test
    fun parse_vacations_fooling_you_official_lyric_video() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Vacations - Fooling You (Official Lyric Video)",
            rawArtist = "Vacations"
        )
        assertEquals("Fooling You", title)
        assertEquals("Vacations", artist)
    }

    @Test
    fun parse_bad_bunny_dakiti_feat_protects_collaboration() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Bad Bunny - DÁKITI (feat. Jhay Cortez) (Official Video)",
            rawArtist = "Bad Bunny"
        )
        assertEquals("DÁKITI (feat. Jhay Cortez)", title)
        assertEquals("Bad Bunny", artist)
    }

    @Test
    fun parse_rosalia_con_collaboration_preserved() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Rosalía - Con Altura (con J Balvin ft. El Guincho) [Official Video]",
            rawArtist = "Rosalía"
        )
        assertEquals("Con Altura (con J Balvin ft. El Guincho)", title)
        assertEquals("Rosalía", artist)
    }

    @Test
    fun parse_queen_bohemian_rhapsody_oficial_with_trailing_spaces() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Queen - Bohemian Rhapsody (Oficial )",
            rawArtist = "Queen"
        )
        assertEquals("Bohemian Rhapsody", title)
        assertEquals("Queen", artist)
    }

    @Test
    fun parse_audio_oficial_brackets_removed() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Song Name [Audio Oficial]",
            rawArtist = "Artist"
        )
        assertEquals("Song Name", title)
        assertEquals("Artist", artist)
    }

    @Test
    fun parse_title_with_no_artist_extracts_from_dash() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Vacations - Fooling You (Official Video)",
            rawArtist = "Desconocido"
        )
        assertEquals("Fooling You", title)
        assertEquals("Vacations", artist)
    }

    @Test
    fun parse_artist_not_duplicated() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Vacations - Fooling You",
            rawArtist = "Vacations"
        )
        assertEquals("Fooling You", title)
        assertEquals("Vacations", artist)
    }

    @Test
    fun parse_ella_se_hizo_deseo_removes_emoji_video_oficial_and_repeated_artist() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Ella Se Hizo DESEO \uD83D\uDE0F - Tito Rojas [Video Oficial]",
            rawArtist = "Tito rojas"
        )
        assertEquals("Ella Se Hizo DESEO", title)
        assertEquals("Tito rojas", artist)
    }

    @Test
    fun parse_ruben_blades_pedro_navaja_no_separator_and_video_original() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Ruben Blades Pedro Navaja Video Original",
            rawArtist = "Ruben blades"
        )
        assertEquals("Pedro Navaja", title)
        assertEquals("Ruben blades", artist)
    }

    @Test
    fun parse_ruben_blades_amor_y_control_letra_oficial() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Ruben Blades - Amor Y Control (Letra Oficial)",
            rawArtist = "Ruben blades"
        )
        assertEquals("Amor Y Control", title)
        assertEquals("Ruben blades", artist)
    }

    @Test
    fun parse_pedro_navaja_audio_original_hd_4k() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Pedro Navaja Audio Original HD 4K",
            rawArtist = "Ruben Blades"
        )
        assertEquals("Pedro Navaja", title)
        assertEquals("Ruben Blades", artist)
    }

    @Test
    fun parse_unparenthesized_ft_guest_and_video_oficial() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Song Name ft. Guest Artist Video Oficial",
            rawArtist = "Main Artist"
        )
        assertEquals("Song Name (ft. Guest Artist)", title)
        assertEquals("Main Artist", artist)
    }

    @Test
    fun parse_slowed_reverbed_normalized() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Main Artist - Song Name slowed/reverbed audio original",
            rawArtist = "Main Artist"
        )
        assertEquals("Song Name (Slowed + Reverb)", title)
        assertEquals("Main Artist", artist)
    }

    @Test
    fun parse_ultra_slowed_normalized() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Main Artist Song Name ultra slowed",
            rawArtist = "Main Artist"
        )
        assertEquals("Song Name (Ultra Slowed)", title)
        assertEquals("Main Artist", artist)
    }

    @Test
    fun parse_reverse_video_original_normalized() {
        val (title, artist) = TrackMetadataParser.parse(
            rawTitle = "Main Artist Song Name reverse video original",
            rawArtist = "Main Artist"
        )
        assertEquals("Song Name (Reverse)", title)
        assertEquals("Main Artist", artist)
    }

    @Test
    fun parse_marc_anthony_audio_parentheses_removed() {
        val (title1, artist1) = TrackMetadataParser.parse(
            rawTitle = "Qué Precio Tiene el Cielo (Audio)",
            rawArtist = "Marc Anthony"
        )
        assertEquals("Qué Precio Tiene el Cielo", title1)
        assertEquals("Marc Anthony", artist1)

        val (title2, artist2) = TrackMetadataParser.parse(
            rawTitle = "Tu Amor Me Hace Bien (Audio)",
            rawArtist = "Marc Anthony"
        )
        assertEquals("Tu Amor Me Hace Bien", title2)
        assertEquals("Marc Anthony", artist2)
    }

    @Test
    fun parse_video_oficial_and_letra_en_espanol_removed() {
        val (title, _) = TrackMetadataParser.parse(
            rawTitle = "Song Name (Video Oficial) (Letra en Español)",
            rawArtist = "Artist"
        )
        assertEquals("Song Name", title)
    }

    @Test
    fun parse_subtitulado_al_espanol_and_trailing_video_removed() {
        val (title, _) = TrackMetadataParser.parse(
            rawTitle = "Song Name (Subtitulado al Español) - Video",
            rawArtist = "Artist"
        )
        assertEquals("Song Name", title)
    }

    @Test
    fun parse_sub_espanol_preserves_slowed_reverb() {
        val (title, _) = TrackMetadataParser.parse(
            rawTitle = "Song Name (Sub. Español) (Slowed + Reverb)",
            rawArtist = "Artist"
        )
        assertEquals("Song Name (Slowed + Reverb)", title)
    }

    @Test
    fun parse_unparenthesized_ft_guest_with_video_removed() {
        val (title, _) = TrackMetadataParser.parse(
            rawTitle = "Song Name ft. Guest (Video)",
            rawArtist = "Artist"
        )
        assertEquals("Song Name (ft. Guest)", title)
    }
}
