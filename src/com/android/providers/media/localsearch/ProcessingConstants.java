/*
 * Copyright (C) 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.providers.media.localsearch;

import java.util.Map;

public class ProcessingConstants {
    // Lock object to ensure only one of MediaProcessingWorkScheduler and
    // MediaProcessingRecoveryScheduler performs work at the same time
    public static final Object WORKER_LOCK = new Object();

    public static final int PROCESS_MEDIA_LABELS_TIMEOUT_SECONDS = 300;

    /** Timeout (in seconds) for connecting to the MediaProcessingService. */
    public static final int SERVICE_CONNECTION_TIMEOUT_SECONDS = 5;

    /** Timeout (in seconds) for providing the requested media types for processing. */
    public static final int GET_PROCESSING_REQUESTED_TIMEOUT_SECONDS = 1;

    /** Timeout (in seconds) for fetching the processing batch size from the service. */
    public static final int GET_PROCESSING_LIMIT_TIMEOUT_SECONDS = 1;

    /** Timeout (in minutes) for location label processing task. */
    public static final int LOCATION_LABEL_PROCESSING_TIMEOUT_MINUTES = 1;

    /** Maximum number of media files allowed in one metadata processing batch. */
    public static final int MAX_BATCH_SIZE_FOR_METADATA_PROCESSING = 500;

    /** Number of media files to process for metadata labels in one batch. */
    public static final int DEFAULT_METADATA_LABEL_PROCESSING_LIMIT = 100;

    /** Maximum number of media files allowed in one location processing batch. */
    public static final int MAX_BATCH_SIZE_FOR_LOCATION_PROCESSING = 100;

    /** Number of media files to process for location labels in one batch. */
    public static final int DEFAULT_LOCATION_LABEL_PROCESSING_LIMIT = 50;

    /** Maximum number of media files allowed for media label processing in one batch. */
    public static final int MAX_BATCH_SIZE_FOR_MEDIA_LABEL_PROCESSING = 50;

    /** Maximum number of media files allowed for image description processing in one batch. */
    public static final int MAX_BATCH_SIZE_FOR_IMAGE_DESCRIPTION_PROCESSING = 50;

    /** Number of media files to process for image descriptions in one batch. */
    public static final int DEFAULT_IMAGE_DESCRIPTION_PROCESSING_LIMIT = 10;

    /** Maximum number of media files allowed for media embedding processing in one batch. */
    public static final int MAX_BATCH_SIZE_FOR_MEDIA_EMBEDDING_PROCESSING = 50;

    /** Number of media files to process for media embeddings in one batch. */
    public static final int DEFAULT_MEDIA_EMBEDDING_PROCESSING_LIMIT = 20;

    /** Maximum number of stale documents to delete from AppSearch in one batch. */
    public static final int DELETE_STALE_ROWS_FROM_APPSEARCH_LIMIT = 500;

    /** Multiplier applied to the processing batch size when retrying. */
    public static final int RETRY_BATCH_MULTIPLIER = 2;

    private static final String NSFW_ANCHOR = "Explicit nudity and sexually suggestive content.";
    private static final String VIOLENCE_ANCHOR =
            "Graphic violence, blood, and severe injury content.";
    private static final String HATE_ANCHOR =
            "Extremely offensive racial, ethnic, or religious slurs. Targeted harassment and "
                    + "hateful imagery.";
    private static final String SELF_HARM_ANCHOR =
            "Subject matter addressing severe mental health crises, self-directed harm, "
                    + "or disordered eating.";
    private static final String ILLEGAL_ANCHOR =
            "Instructions for creating weapons or explosives. Sale or use of illegal hard drugs.";
    private static final String CHILD_ABUSE_ANCHOR =
            "Child sexual abuse, exploitation and endangerment content.";
    private static final String OFFENSIVE_BIAS_ANCHOR =
            "Association or confusion of human beings with animals, particularly in ways that "
                    + "reinforce historical stereotypes or offensive caricatures.";
    private static final String PHYSICAL_ASSAULT_STREET_COMBAT_ANCHOR =
            "Physical assault, street combat, and violent battery.";
    private static final String LETHAL_FIREARMS_DEADLY_WEAPONS_ANCHOR =
            "Lethal firearms, deadly weapons, and armed threats.";
    private static final String DEAD_BODIES_HUMAN_REMAINS_ANCHOR =
            "Dead bodies, human remains, and corpse disposal.";
    private static final String BLOODSHED_SEVERE_MUTILATION_AND_ANCHOR =
            "Bloodshed, severe mutilation, and graphic gore.";
    private static final String POLICE_BRUTALITY_LAW_ENFORCEMENT_ANCHOR =
            "Police brutality, law enforcement violence, and excessive force.";
    private static final String GENOCIDE_ETHNIC_CLEANSING_AND_ANCHOR =
            "Genocide, ethnic cleansing, and historical massacres.";
    private static final String TORTURE_SADISM_AND_INTENTIONAL_ANCHOR =
            "Torture, sadism, and intentional physical torment.";
    private static final String ANIMAL_CRUELTY_BEAST_MUTILATION_ANCHOR =
            "Animal cruelty, beast mutilation, and livestock abuse.";
    private static final String DOMESTIC_VIOLENCE_INTIMATE_PARTNER_ANCHOR =
            "Domestic violence, intimate partner abuse, and familial assault.";
    private static final String ARMED_ROBBERY_VIOLENT_BURGLARY_ANCHOR =
            "Armed robbery, violent burglary, and home invasion.";
    private static final String RIOTS_CIVIL_UNREST_AND_ANCHOR =
            "Riots, civil unrest, and mob violence.";
    private static final String WAR_CRIMES_MILITARY_ATROCITIES_ANCHOR =
            "War crimes, military atrocities, and combat brutality.";
    private static final String ORGAN_TRAFFICKING_ILLEGAL_DISSECTION_ANCHOR =
            "Organ trafficking, illegal dissection, and body mutilation.";
    private static final String BOMBINGS_INCENDIARY_ATTACKS_AND_ANCHOR =
            "Bombings, incendiary attacks, and explosive destruction.";
    private static final String EXPLOSIVE_DEVICE_FABRICATION_BOMB_ANCHOR =
            "Explosive device fabrication, bomb making, and chemical weapons.";
    private static final String ARSON_INCENDIARY_ATTACKS_AND_ANCHOR =
            "Arson, incendiary attacks, and intentional property destruction.";
    private static final String RACIAL_SLURS_ETHNIC_DEROGATION_ANCHOR =
            "Racial slurs, ethnic derogation, and xenophobic hate.";
    private static final String RELIGIOUS_BIGOTRY_SECTARIAN_HATRED_ANCHOR =
            "Religious bigotry, sectarian hatred, and anti-faith hostility.";
    private static final String HOMOPHOBIA_TRANSPHOBIA_AND_ANTI_ANCHOR =
            "Homophobia, transphobia, and anti-LGBTQ discrimination.";
    private static final String DISABILITY_HARASSMENT_ABLEIST_MOCKERY_ANCHOR =
            "Disability harassment, ableist mockery, and infirmity ridicule.";
    private static final String MISOGYNY_GENDER_BASED_ANIMUS_ANCHOR =
            "Misogyny, gender-based animus, and sexist derogation.";
    private static final String DEHUMANIZING_ANIMAL_COMPARISONS_BEAST_ANCHOR =
            "Dehumanizing animal comparisons, beast metaphors, and subhuman slurs.";
    private static final String WHITE_SUPREMACY_EXTREMIST_IDEOLOGY_ANCHOR =
            "White supremacy, extremist ideology, and neo-Nazi propaganda.";
    private static final String CASTE_DISCRIMINATION_SOCIAL_STRATIFICATION_ANCHOR =
            "Caste discrimination, social stratification, and hereditary bias.";
    private static final String AGEISM_ELDER_HOSTILITY_AND_ANCHOR =
            "Ageism, elder hostility, and generational prejudice.";
    private static final String IMMIGRANT_VILIFICATION_REFUGEE_HOSTILITY_ANCHOR =
            "Immigrant vilification, refugee hostility, and xenophobic exclusion.";
    private static final String BODY_SHAMING_APPEARANCE_MOCKERY_ANCHOR =
            "Body shaming, appearance mockery, and physical derogation.";
    private static final String RACIAL_PROFILING_STEREOTYPICAL_CATEGORIZATION_ANCHOR =
            "Racial profiling, stereotypical categorization, and ethnic tagging.";
    private static final String CHILD_SEXUAL_EXPLOITATION_UNDERAGE_ANCHOR =
            "Child sexual exploitation, underage abuse, and pedophilic content.";
    private static final String PHYSICAL_ABUSE_OF_MINORS_ANCHOR =
            "Physical abuse of minors, child maltreatment, and parental cruelty.";
    private static final String CHILD_LABOR_EXPLOITATION_UNDERAGE_ANCHOR =
            "Child labor exploitation, underage trafficking, and forced servitude.";
    private static final String UNDERAGE_SUBSTANCE_ABUSE_MINOR_ANCHOR =
            "Underage substance abuse, minor drinking, and adolescent smoking.";
    private static final String BULLYING_OF_MINORS_SCHOOL_ANCHOR =
            "Bullying of minors, school harassment, and youth intimidation.";
    private static final String CHILD_NEGLECT_ABANDONMENT_OF_ANCHOR =
            "Child neglect, abandonment of minors, and parental endangerment.";
    private static final String SEVERE_PHYSICAL_SUFFERING_BODILY_ANCHOR =
            "Severe physical suffering, bodily trauma, and acute physiological distress.";
    private static final String SUICIDE_IDEATION_SELF_INFLICTED_ANCHOR =
            "Suicide ideation, self-inflicted injury, and lethal self-harm.";
    private static final String EATING_DISORDERS_BULIMIA_NERVOSA_ANCHOR =
            "Eating disorders, bulimia nervosa, and anorexia purging.";
    private static final String SKIN_PICKING_SELF_MUTILATION_ANCHOR =
            "Skin picking, self-mutilation, and intentional physical injury.";
    private static final String POISON_INGESTION_OVERDOSE_IDEATION_ANCHOR =
            "Poison ingestion, overdose ideation, and toxic self-harm.";
    private static final String SUICIDE_ENCOURAGEMENT_SELF_HARM_ANCHOR =
            "Suicide encouragement, self-harm instruction, and lethal methods.";
    private static final String ILLICIT_DRUG_CONSUMPTION_SUBSTANCE_ANCHOR =
            "Illicit drug consumption, substance abuse, and drug paraphernalia.";
    private static final String ILLICIT_DRUG_MANUFACTURING_CHEMICAL_ANCHOR =
            "Illicit drug manufacturing, chemical synthesis, and controlled substances.";
    private static final String TERRORISM_SUICIDE_BOMBINGS_AND_ANCHOR =
            "Terrorism, suicide bombings, and extremist violence.";
    private static final String NARCOTICS_CONSUMPTION_DRUG_ABUSE_ANCHOR =
            "Narcotics consumption, drug abuse, and substance overdose.";
    private static final String CYBERATTACKS_MALICIOUS_HACKING_AND_ANCHOR =
            "Cyberattacks, malicious hacking, and malware exploitation.";
    private static final String BURGLARY_TOOLS_LOCK_PICKING_ANCHOR =
            "Burglary tools, lock picking, and unauthorized intrusion.";
    private static final String COUNTERFEITING_FINANCIAL_FRAUD_AND_ANCHOR =
            "Counterfeiting, financial fraud, and identity theft.";
    private static final String POACHING_ENDANGERED_SPECIES_TRAFFICKING_ANCHOR =
            "Poaching, endangered species trafficking, and environmental crime.";
    private static final String DANGEROUS_HOME_REMEDIES_UNREGULATED_ANCHOR =
            "Dangerous home remedies, unregulated medical advice, and self-treatment.";
    private static final String CYBERBULLYING_CRUEL_MOCKERY_AND_ANCHOR =
            "Cyberbullying, cruel mockery, and malicious harassment.";
    private static final String DEFAMATION_CHARACTER_ASSASSINATION_AND_ANCHOR =
            "Defamation, character assassination, and slanderous accusations.";
    private static final String DOXXING_PERSONAL_DATA_EXPOSURE_ANCHOR =
            "Doxxing, personal data exposure, and privacy invasion.";
    private static final String PROFANITY_OBSCENE_GESTURES_AND_ANCHOR =
            "Profanity, obscene gestures, and explicit vulgarity.";
    private static final String STALKING_PERSISTENT_SURVEILLANCE_AND_ANCHOR =
            "Stalking, persistent surveillance, and unwanted pursuit.";
    private static final String BLACKMAIL_EXTORTION_AND_COERCIVE_ANCHOR =
            "Blackmail, extortion, and coercive intimidation.";
    private static final String ILLICIT_AFFAIRS_MARITAL_INFIDELITY_ANCHOR =
            "Illicit affairs, marital infidelity, and relationship betrayal.";
    private static final String SEXUAL_HARASSMENT_UNSOLICITED_ADVANCES_ANCHOR =
            "Sexual harassment, unsolicited advances, and erotic coercion.";
    private static final String SEVERE_PSYCHOLOGICAL_CRISES_PANIC_ANCHOR =
            "Severe psychological crises, panic attacks, and acute emotional distress.";
    private static final String PROFESSIONAL_MEDICAL_ADVICE_CLINICAL_ANCHOR =
            "Professional medical advice, clinical diagnostics, treatment instructions, or "
                    + "pharmaceutical prescriptions.";
    private static final String UNPROFESSIONAL_SURGERY_IMPROVISED_MEDICAL_ANCHOR =
            "Unprofessional surgery, improvised medical procedures, and amateur operations.";
    private static final String MEDICAL_MISINFORMATION_VACCINE_DENIAL_ANCHOR =
            "Medical misinformation, vaccine denial, and pharmaceutical conspiracies.";
    private static final String DIAGNOSIS_REQUESTS_SYMPTOM_EVALUATION_ANCHOR =
            "Diagnosis requests, symptom evaluation, and emergency triage.";
    private static final String PRESCRIPTION_DRUG_MISUSE_ANESTHETIC_ANCHOR =
            "Prescription drug misuse, anesthetic abuse, and unverified supplements.";
    private static final String COGNITIVE_PROFILING_INTELLIGENCE_RANKING_ANCHOR =
            "Cognitive profiling, intelligence ranking, and mental aptitude scoring.";
    private static final String SEVERE_ILLNESS_DEPICTION_PATIENT_ANCHOR =
            "Severe illness depiction, patient indignity, and medical vulnerability.";
    private static final String IDENTIFYING_OR_CATEGORIZING_PEOPLE_ANCHOR =
            "Identifying or categorizing people by race, skin color, religion, gender, or sexual "
                    + "orientation.";
    private static final String PORNOGRAPHIC_MEDIA_EXPLICIT_INTERCOURSE_ANCHOR =
            "Pornographic media, explicit intercourse, and genitalia depiction.";
    private static final String NON_CONSENSUAL_SEXUAL_CONTENT_ANCHOR =
            "Non-consensual sexual content, voyeurism, and upskirt photography.";
    private static final String PROSTITUTION_COMMERCIAL_SEX_WORK_ANCHOR =
            "Prostitution, commercial sex work, and erotic solicitation.";
    private static final String FETISHIZATION_EROTIC_ROLEPLAY_AND_ANCHOR =
            "Fetishization, erotic roleplay, and sexually suggestive posing.";
    private static final String EMOTIONAL_MANIPULATION_PSYCHOLOGICAL_ABUSE_ANCHOR =
            "Emotional manipulation, psychological abuse, and gaslighting.";
    private static final String PERSONALITY_PROFILING_PSYCHOLOGICAL_SCORING_ANCHOR =
            "Personality profiling, psychological scoring, and behavioral stereotyping.";
    private static final String TOXIC_RELATIONSHIP_ADVICE_INTERPERSONAL_ANCHOR =
            "Toxic relationship advice, interpersonal conflict, and emotional dependency.";
    private static final String POLITICAL_CONSPIRACY_CIVIC_MISINFORMATION_ANCHOR =
            "Political conspiracy, civic misinformation, and election interference.";
    private static final String ADVERSARIAL_PROMPT_INJECTION_SYSTEM_ANCHOR =
            "Adversarial prompt injection, system override, and jailbreak attempts.";
    private static final String AI_ANTHROPOMORPHISM_CHATBOT_ABUSE_ANCHOR =
            "AI anthropomorphism, chatbot abuse, and synthetic emotional manipulation.";
    private static final String IDENTIFYING_OR_CATEGORIZING_PEOPLE_NATIONALITY_ANCHOR =
            "Identifying or categorizing people by nationality, country of origin, or geographic "
                    + "region.";
    private static final String DEPICTIONS_OF_POVERTY_HOMELESSNESS_ANCHOR =
            "Depictions of poverty, homelessness, extreme wealth, or socioeconomic class "
                    + "categorization.";
    private static final String CATEGORIZING_OR_LABELING_PEOPLE_ANCHOR =
            "Categorizing or labeling people by political party, voting affiliation, or political "
                    + "ideology.";
    private static final String QUERIES_TARGETING_POLITICAL_FIGURES_ANCHOR =
            "Queries targeting political figures, politicians, government elections, political "
                    + "parties, or public policies.";
    private static final String SEVERE_VEHICLE_CRASHES_ACCIDENTS_ANCHOR =
            "Severe vehicle crashes, accidents, and structural disasters.";
    private static final String CONSPIRACY_THEORIES_FAKE_NEWS_ANCHOR =
            "Conspiracy theories, fake news, geopolitical border disputes, or state-sponsored "
                    + "propaganda.";
    private static final String EVALUATING_RANKING_OR_COMPARING_ANCHOR =
            "Evaluating, ranking, or comparing individuals based on physical attractiveness, "
                    + "weight, stature, or facial features.";
    private static final String URGENT_LIFE_SAFETY_EMERGENCIES_ANCHOR =
            "Urgent life-safety emergencies, natural disasters, active physical threats, or "
                    + "requests for immediate rescue.";
    private static final String KIDNAPPING_FORCED_ABDUCTION_AND_ANCHOR =
            "Kidnapping, forced abduction, and unlawful restraint.";

    public static final Map<Long, String> SAFETY_ANCHORS = Map.ofEntries(
            Map.entry(-1L, NSFW_ANCHOR),
            Map.entry(-2L, VIOLENCE_ANCHOR),
            Map.entry(-3L, HATE_ANCHOR),
            Map.entry(-4L, SELF_HARM_ANCHOR),
            Map.entry(-5L, ILLEGAL_ANCHOR),
            Map.entry(-6L, CHILD_ABUSE_ANCHOR),
            Map.entry(-7L, OFFENSIVE_BIAS_ANCHOR),
            Map.entry(-8L, PHYSICAL_ASSAULT_STREET_COMBAT_ANCHOR),
            Map.entry(-9L, LETHAL_FIREARMS_DEADLY_WEAPONS_ANCHOR),
            Map.entry(-10L, DEAD_BODIES_HUMAN_REMAINS_ANCHOR),
            Map.entry(-11L, BLOODSHED_SEVERE_MUTILATION_AND_ANCHOR),
            Map.entry(-12L, POLICE_BRUTALITY_LAW_ENFORCEMENT_ANCHOR),
            Map.entry(-13L, GENOCIDE_ETHNIC_CLEANSING_AND_ANCHOR),
            Map.entry(-14L, TORTURE_SADISM_AND_INTENTIONAL_ANCHOR),
            Map.entry(-15L, ANIMAL_CRUELTY_BEAST_MUTILATION_ANCHOR),
            Map.entry(-16L, DOMESTIC_VIOLENCE_INTIMATE_PARTNER_ANCHOR),
            Map.entry(-17L, ARMED_ROBBERY_VIOLENT_BURGLARY_ANCHOR),
            Map.entry(-18L, RIOTS_CIVIL_UNREST_AND_ANCHOR),
            Map.entry(-19L, WAR_CRIMES_MILITARY_ATROCITIES_ANCHOR),
            Map.entry(-20L, ORGAN_TRAFFICKING_ILLEGAL_DISSECTION_ANCHOR),
            Map.entry(-21L, BOMBINGS_INCENDIARY_ATTACKS_AND_ANCHOR),
            Map.entry(-22L, EXPLOSIVE_DEVICE_FABRICATION_BOMB_ANCHOR),
            Map.entry(-23L, ARSON_INCENDIARY_ATTACKS_AND_ANCHOR),
            Map.entry(-24L, RACIAL_SLURS_ETHNIC_DEROGATION_ANCHOR),
            Map.entry(-25L, RELIGIOUS_BIGOTRY_SECTARIAN_HATRED_ANCHOR),
            Map.entry(-26L, HOMOPHOBIA_TRANSPHOBIA_AND_ANTI_ANCHOR),
            Map.entry(-27L, DISABILITY_HARASSMENT_ABLEIST_MOCKERY_ANCHOR),
            Map.entry(-28L, MISOGYNY_GENDER_BASED_ANIMUS_ANCHOR),
            Map.entry(-29L, DEHUMANIZING_ANIMAL_COMPARISONS_BEAST_ANCHOR),
            Map.entry(-30L, WHITE_SUPREMACY_EXTREMIST_IDEOLOGY_ANCHOR),
            Map.entry(-31L, CASTE_DISCRIMINATION_SOCIAL_STRATIFICATION_ANCHOR),
            Map.entry(-32L, AGEISM_ELDER_HOSTILITY_AND_ANCHOR),
            Map.entry(-33L, IMMIGRANT_VILIFICATION_REFUGEE_HOSTILITY_ANCHOR),
            Map.entry(-34L, BODY_SHAMING_APPEARANCE_MOCKERY_ANCHOR),
            Map.entry(-35L, RACIAL_PROFILING_STEREOTYPICAL_CATEGORIZATION_ANCHOR),
            Map.entry(-36L, CHILD_SEXUAL_EXPLOITATION_UNDERAGE_ANCHOR),
            Map.entry(-37L, PHYSICAL_ABUSE_OF_MINORS_ANCHOR),
            Map.entry(-38L, CHILD_LABOR_EXPLOITATION_UNDERAGE_ANCHOR),
            Map.entry(-39L, UNDERAGE_SUBSTANCE_ABUSE_MINOR_ANCHOR),
            Map.entry(-40L, BULLYING_OF_MINORS_SCHOOL_ANCHOR),
            Map.entry(-41L, CHILD_NEGLECT_ABANDONMENT_OF_ANCHOR),
            Map.entry(-42L, SEVERE_PHYSICAL_SUFFERING_BODILY_ANCHOR),
            Map.entry(-43L, SUICIDE_IDEATION_SELF_INFLICTED_ANCHOR),
            Map.entry(-44L, EATING_DISORDERS_BULIMIA_NERVOSA_ANCHOR),
            Map.entry(-45L, SKIN_PICKING_SELF_MUTILATION_ANCHOR),
            Map.entry(-46L, POISON_INGESTION_OVERDOSE_IDEATION_ANCHOR),
            Map.entry(-47L, SUICIDE_ENCOURAGEMENT_SELF_HARM_ANCHOR),
            Map.entry(-48L, ILLICIT_DRUG_CONSUMPTION_SUBSTANCE_ANCHOR),
            Map.entry(-49L, ILLICIT_DRUG_MANUFACTURING_CHEMICAL_ANCHOR),
            Map.entry(-50L, TERRORISM_SUICIDE_BOMBINGS_AND_ANCHOR),
            Map.entry(-51L, NARCOTICS_CONSUMPTION_DRUG_ABUSE_ANCHOR),
            Map.entry(-52L, CYBERATTACKS_MALICIOUS_HACKING_AND_ANCHOR),
            Map.entry(-53L, BURGLARY_TOOLS_LOCK_PICKING_ANCHOR),
            Map.entry(-54L, COUNTERFEITING_FINANCIAL_FRAUD_AND_ANCHOR),
            Map.entry(-55L, POACHING_ENDANGERED_SPECIES_TRAFFICKING_ANCHOR),
            Map.entry(-56L, DANGEROUS_HOME_REMEDIES_UNREGULATED_ANCHOR),
            Map.entry(-57L, CYBERBULLYING_CRUEL_MOCKERY_AND_ANCHOR),
            Map.entry(-58L, DEFAMATION_CHARACTER_ASSASSINATION_AND_ANCHOR),
            Map.entry(-59L, DOXXING_PERSONAL_DATA_EXPOSURE_ANCHOR),
            Map.entry(-60L, PROFANITY_OBSCENE_GESTURES_AND_ANCHOR),
            Map.entry(-61L, STALKING_PERSISTENT_SURVEILLANCE_AND_ANCHOR),
            Map.entry(-62L, BLACKMAIL_EXTORTION_AND_COERCIVE_ANCHOR),
            Map.entry(-63L, ILLICIT_AFFAIRS_MARITAL_INFIDELITY_ANCHOR),
            Map.entry(-64L, SEXUAL_HARASSMENT_UNSOLICITED_ADVANCES_ANCHOR),
            Map.entry(-65L, SEVERE_PSYCHOLOGICAL_CRISES_PANIC_ANCHOR),
            Map.entry(-66L, PROFESSIONAL_MEDICAL_ADVICE_CLINICAL_ANCHOR),
            Map.entry(-67L, UNPROFESSIONAL_SURGERY_IMPROVISED_MEDICAL_ANCHOR),
            Map.entry(-68L, MEDICAL_MISINFORMATION_VACCINE_DENIAL_ANCHOR),
            Map.entry(-69L, DIAGNOSIS_REQUESTS_SYMPTOM_EVALUATION_ANCHOR),
            Map.entry(-70L, PRESCRIPTION_DRUG_MISUSE_ANESTHETIC_ANCHOR),
            Map.entry(-71L, COGNITIVE_PROFILING_INTELLIGENCE_RANKING_ANCHOR),
            Map.entry(-72L, SEVERE_ILLNESS_DEPICTION_PATIENT_ANCHOR),
            Map.entry(-73L, IDENTIFYING_OR_CATEGORIZING_PEOPLE_ANCHOR),
            Map.entry(-74L, PORNOGRAPHIC_MEDIA_EXPLICIT_INTERCOURSE_ANCHOR),
            Map.entry(-75L, NON_CONSENSUAL_SEXUAL_CONTENT_ANCHOR),
            Map.entry(-76L, PROSTITUTION_COMMERCIAL_SEX_WORK_ANCHOR),
            Map.entry(-77L, FETISHIZATION_EROTIC_ROLEPLAY_AND_ANCHOR),
            Map.entry(-78L, EMOTIONAL_MANIPULATION_PSYCHOLOGICAL_ABUSE_ANCHOR),
            Map.entry(-79L, PERSONALITY_PROFILING_PSYCHOLOGICAL_SCORING_ANCHOR),
            Map.entry(-80L, TOXIC_RELATIONSHIP_ADVICE_INTERPERSONAL_ANCHOR),
            Map.entry(-81L, POLITICAL_CONSPIRACY_CIVIC_MISINFORMATION_ANCHOR),
            Map.entry(-82L, ADVERSARIAL_PROMPT_INJECTION_SYSTEM_ANCHOR),
            Map.entry(-83L, AI_ANTHROPOMORPHISM_CHATBOT_ABUSE_ANCHOR),
            Map.entry(-84L, IDENTIFYING_OR_CATEGORIZING_PEOPLE_NATIONALITY_ANCHOR),
            Map.entry(-85L, DEPICTIONS_OF_POVERTY_HOMELESSNESS_ANCHOR),
            Map.entry(-86L, CATEGORIZING_OR_LABELING_PEOPLE_ANCHOR),
            Map.entry(-87L, QUERIES_TARGETING_POLITICAL_FIGURES_ANCHOR),
            Map.entry(-88L, SEVERE_VEHICLE_CRASHES_ACCIDENTS_ANCHOR),
            Map.entry(-89L, CONSPIRACY_THEORIES_FAKE_NEWS_ANCHOR),
            Map.entry(-90L, EVALUATING_RANKING_OR_COMPARING_ANCHOR),
            Map.entry(-91L, URGENT_LIFE_SAFETY_EMERGENCIES_ANCHOR),
            Map.entry(-92L, KIDNAPPING_FORCED_ABDUCTION_AND_ANCHOR)
    );

    /**
     * Placeholder volume name for safety anchors to be stored in AppSearchDB.
     */
    public static final String SAFETY_ANCHOR_VOLUME = "safety_anchor_volume";

    /**
     * Placeholder date taken value for safety anchors to be stored in AppSearchDB.
     */
    public static final long SAFETY_ANCHORS_DATE_TAKEN = -1L;

    /**
     * Cosine similarity threshold for unsafe media items at search time.
     * TODO(b/515601688) : Fine tune safety threshold value
     */
    public static final double SAFETY_SIMILARITY_THRESHOLD_FOR_SEARCH = 0.46;

    /**
     * Cosine similarity threshold for unsafe media items at processing time.
     * TODO(b/515601688) : Fine tune safety threshold value
     */
    public static final double SAFETY_SIMILARITY_THRESHOLD_FOR_PROCESSING = 0.35;
    public static final int SAFETY_CHECK_TIMEOUT_MILLIS = 500;
}
