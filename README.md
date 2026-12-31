# imdbplay

Android WebView wrapper for VidBolt's documented TMDB movie and TV iframe embeds.

- Movie mode is selected by default.
- Switch between Movie and TV.
- Enter a TMDB ID and press Play.
- Season and episode fields appear only in TV mode; both default to 1.
- The black player area stays blank until Play is pressed.

Embed formats:
- Movie: `https://vidbolt.xyz/movie/{tmdb_id}`
- TV: `https://vidbolt.xyz/tv/{tmdb_id}/{season}/{episode}`

Run the `workflow_dispatch` GitHub Actions workflow to build the debug APK.
Playback availability and content are controlled by VidBolt. Use content you are
authorized to access.
