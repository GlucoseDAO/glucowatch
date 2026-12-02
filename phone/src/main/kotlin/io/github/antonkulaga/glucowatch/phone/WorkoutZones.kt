package io.github.antonkulaga.glucowatch.phone

object WorkoutZones {
    fun read(context: android.content.Context): List<Int> = context.getSharedPreferences("workout-zones", android.content.Context.MODE_PRIVATE)
        .getString("boundaries", glucowatch.core.WorkoutAnalysis.defaultHeartBoundaries.joinToString(",")).orEmpty().split(',').mapNotNull(String::toIntOrNull)
        .takeIf { it.size == 4 && it == it.sorted().distinct() && it.all { b -> b in 1..250 } } ?: emptyList()
    fun save(context: android.content.Context, values: List<Int>) {
        context.getSharedPreferences("workout-zones", android.content.Context.MODE_PRIVATE).edit().putString("boundaries", values.joinToString(",")).apply()
        WorkoutUpdates.changed()
    }
    fun pace(context: android.content.Context): List<Int> = context.getSharedPreferences("workout-zones",android.content.Context.MODE_PRIVATE)
        .getString("paceBoundaries",null)?.split(',')?.mapNotNull(String::toIntOrNull)
        ?.takeIf { it.size==5&&it==it.sorted().distinct()&&it.all { b->b>0 } }
        ?: glucowatch.core.WorkoutAnalysis.defaultPaceBoundaries
    fun savePace(context: android.content.Context,values: List<Int>) {
        context.getSharedPreferences("workout-zones",android.content.Context.MODE_PRIVATE).edit().putString("paceBoundaries",values.joinToString(",")).apply()
        WorkoutUpdates.changed()
    }
}
