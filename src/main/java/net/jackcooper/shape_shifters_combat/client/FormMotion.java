package net.jackcooper.shape_shifters_combat.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.zigythebird.playeranim.animation.PlayerAnimResources;
import com.zigythebird.playeranimcore.animation.Animation;
import com.zigythebird.playeranimcore.animation.AnimationController;
import com.zigythebird.playeranimcore.animation.AnimationData;
import com.zigythebird.playeranimcore.animation.keyframe.BoneAnimation;
import com.zigythebird.playeranimcore.bones.PlayerAnimBone;
import com.zigythebird.playeranimcore.enums.PlayState;
import com.zigythebird.playeranimcore.loading.UniversalAnimLoader;
import com.zigythebird.playeranimcore.math.Vec3f;
import com.zigythebird.playeranimcore.molang.MolangLoader;
import net.jackcooper.shape_shifters_combat.game.Form;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RotationAxis;
import software.bernie.geckolib.cache.object.GeoBone;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Applies SSC's PlayerAnimator tracks to a private form skeleton, independent of the real player. */
final class FormMotion {
    private static final Map<Identifier, Track> TRACKS = new HashMap<>();
    private final Track idle, walk, strike, cast;
    private final List<Joint> joints = new ArrayList<>();
    private final List<Chain> chains = new ArrayList<>();
    private final List<GeoBone> eyes = new ArrayList<>();
    private final boolean feral, archer;
    private final GeoBone head, torso, right, left;
    private final float[] pose = new float[6];

    static void clear() { TRACKS.clear(); }

    // A player stores a whole-tick cursor. Share those cursors across units and only set the
    // fractional part while sampling; never copy or resample the animation's keyframes.
    private static final class Track {
        final Animation clip;
        final boolean looping;
        final Map<Integer, Sampler> frames = new HashMap<>();

        Track(Identifier id) {
            clip = PlayerAnimResources.getAnimationOptional(id).orElseThrow(
                    () -> new IllegalStateException("Missing SSC PlayerAnimator track " + id));
            looping = clip.loopType() != Animation.LoopType.PLAY_ONCE
                    && clip.loopType() != Animation.LoopType.HOLD_ON_LAST_FRAME;
        }

        Sampler at(float tick) {
            float length = Math.max(1, clip.length());
            float t = looping ? tick % length : Math.min(tick, length);
            if (!looping && t >= length) t = Math.nextDown(length);
            int i = (int) t;
            var player = frames.computeIfAbsent(i, n -> new Sampler(clip, n));
            player.setupAnim(new AnimationData(0, t - i));
            return player;
        }

        static Track of(Identifier id) { return id == null ? null : TRACKS.computeIfAbsent(id, Track::new); }
    }

    // Samples a PAL clip through a private controller, without attaching to a real player.
    private static final class Sampler extends AnimationController {
        private final Animation clip;

        Sampler(Animation clip, int startTick) {
            super((controller, state, setter) -> PlayState.STOP, MolangLoader::createNewEngine);
            this.clip = clip;
            for (String bone : clip.boneAnimations().keySet()) registerPlayerAnimBone(bone);
            triggerAnimation(clip, startTick);
        }

        @Override public void registerBones() {}

        @Override public Vec3f getBonePosition(String name) { return Vec3f.ZERO; }

        private static Vec3f defaultPosition(String legacy) {
            return switch (legacy) {
                case "rightArm" -> new Vec3f(-5, 2, 0);
                case "leftArm" -> new Vec3f(5, 2, 0);
                case "rightLeg" -> new Vec3f(-1.9f, 12, 0.1f);
                case "leftLeg" -> new Vec3f(1.9f, 12, 0.1f);
                default -> Vec3f.ZERO;
            };
        }

        // PlayerAnimator's RotationAxis.clampToRadian wraps to [-PI, PI).
        private static float radian(float value) {
            double tau = Math.PI * 2;
            double wrapped = (value + Math.PI) % tau;
            if (wrapped < 0) wrapped += tau;
            return (float) (wrapped - Math.PI);
        }

        @Override
        public PlayerAnimBone get3DTransform(PlayerAnimBone bone) {
            BoneAnimation anim = clip.getBone(bone.getName());
            if (anim == null) return bone;
            PlayerAnimBone result = super.get3DTransform(bone);
            // FormMotion formulas expect the values of PlayerAnimator's GeckoLibSerializer, which
            // flips limb Y, flips body X/Y rotations, scales body position to blocks and adds part defaults.
            String legacy = UniversalAnimLoader.restorePlayerBoneName(bone.getName());
            boolean body = "body".equals(legacy);
            Vec3f defaults = defaultPosition(legacy);
            if (anim.positionKeyFrames().xKeyframes().isEmpty()) result.positionX = defaults.x();
            else result.positionX = (body ? -result.positionX / 16f : result.positionX) + defaults.x();
            if (anim.positionKeyFrames().yKeyframes().isEmpty()) result.positionY = defaults.y();
            else result.positionY = (body ? result.positionY / 16f : -result.positionY) + defaults.y();
            if (anim.positionKeyFrames().zKeyframes().isEmpty()) result.positionZ = defaults.z();
            else result.positionZ = (body ? result.positionZ / 16f : result.positionZ) + defaults.z();
            result.rotX = anim.rotationKeyFrames().xKeyframes().isEmpty() ? 0 : radian(body ? -result.rotX : result.rotX);
            result.rotY = anim.rotationKeyFrames().yKeyframes().isEmpty() ? 0 : radian(body ? -result.rotY : result.rotY);
            result.rotZ = anim.rotationKeyFrames().zKeyframes().isEmpty() ? 0 : radian(result.rotZ);
            return result;
        }
    }

    private record Joint(String part, GeoBone bone, float pivotX, float pivotY) {}
    private record Chain(GeoBone bone, String type, int offset) {}

    FormMotion(Form form, FormAssets assets, Map<String, GeoBone> bones) {
        archer = form.look == Form.Look.FALLEN;
        idle = Track.of(assets.idle());
        walk = Track.of(assets.walk());
        strike = Track.of(assets.attack());
        cast = Track.of(assets.cast());
        feral = assets.idle().getPath().startsWith("form_feral_");
        head = bones.get("bipedHead");
        torso = bones.get("bipedBody");
        left = bones.get("bipedLeftArm");
        right = bones.get("bipedRightArm");
        joints.add(new Joint("body", null, 0, 0));
        bind("head", head, 0, 0);
        bind("torso", torso, 0, 0);
        bind("rightArm", right, -5, 2);
        bind("leftArm", left, 5, 2);
        bind("rightLeg", bones.get("bipedRightLeg"), -2, 12);
        bind("leftLeg", bones.get("bipedLeftLeg"), 2, 12);
        assets.extraParts().forEach((part, name) -> bind(part, bones.get(name), 0, 0));
        JsonObject config = assets.animationConfig();
        for (String type : List.of("tail", "head_tail", "wing_l", "wing_r")) {
            if (!config.has(type)) continue;
            JsonObject data = config.getAsJsonObject(type).getAsJsonObject("chain");
            if (data == null) continue;
            data.entrySet().forEach(e -> {
                if (!e.getValue().isJsonArray()) return;
                int n = 0;
                for (JsonElement suffix : e.getValue().getAsJsonArray()) {
                    GeoBone bone = bones.get(e.getKey() + "_" + suffix.getAsString());
                    if (bone != null) chains.add(new Chain(bone, type, n++));
                }
            });
        }
        if (config.has("eye_blink")) {
            var ids = config.getAsJsonObject("eye_blink").get("eye");
            if (ids != null && ids.isJsonArray()) ids.getAsJsonArray().forEach(id -> addEye(bones, id));
            else if (ids != null) addEye(bones, ids);
        }
    }

    private void addEye(Map<String, GeoBone> bones, JsonElement id) {
        GeoBone eye = bones.get(id.getAsString());
        if (eye != null) eyes.add(eye);
    }

    private void bind(String part, GeoBone bone, float x, float y) {
        if (bone != null) joints.add(new Joint(UniversalAnimLoader.getCorrectPlayerBoneName(part), bone, x, y));
    }

    void apply(MatrixStack m, float time, float stride, float moving, float attack, boolean skill, float hurt) {
        var rest = idle.at(time * 20);
        var gait = moving > 0 ? walk.at(stride * 20) : null;
        Track action = skill ? cast : archer ? null : strike;
        float phase = archer && skill ? FallenBow.summonPhase(attack) : attack;
        var hit = phase < 0 || action == null ? null : action.at(phase * Math.max(1, action.clip.length()));
        float weight = hit == null ? 0 : Math.min(1, Math.min(phase * 12, (1 - phase) * 7));
        float breath = MathHelper.sin(time * 3.15f) * (1 - moving);
        for (Joint j : joints) {
            sample(rest, j, 1);
            if (gait != null) sample(gait, j, moving);
            if (hit != null) sample(hit, j, weight);
            GeoBone b = j.bone;
            if (b == null) {
                // PlayerAnimator's body is measured in blocks about the waist; torso is a separate bone.
                m.translate(pose[0], pose[1] + .75f + .011f * breath, -pose[2]);
                m.multiply(RotationAxis.POSITIVE_Z.rotation(pose[5]));
                m.multiply(RotationAxis.POSITIVE_Y.rotation(pose[4]));
                m.multiply(RotationAxis.POSITIVE_X.rotation(-pose[3]));
                m.translate(0, -.75f, 0);
            } else {
                b.updatePosition(j.pivotX - pose[0], j.pivotY - pose[1], 0f - pose[2]);
                b.updateRotation(pose[3], -pose[4], b == torso ? pose[5] : -pose[5]);
            }
        }
        for (Chain chain : chains) {
            GeoBone b = chain.bone;
            int n = chain.offset;
            float sway = MathHelper.cos(time * 3.33f - n * .7854f) * .055f;
            if (chain.type.equals("tail") && n == 0) sway = MathHelper.lerp(moving, sway, MathHelper.cos(stride * 9) * .28f);
            if (chain.type.startsWith("wing")) {
                if (n == 0) b.setRotY((chain.type.equals("wing_l") ? -1 : 1) * (.7854f - .47f * MathHelper.cos(time * 7)));
            } else if (feral && chain.type.equals("tail")) b.setRotZ(b.getRotZ() + sway);
            else b.setRotY(b.getRotY() - sway);
        }
        float blink = MathHelper.clamp(Math.abs(time % 3.7f - 3.55f) * 12, .02f, 1);
        for (GeoBone eye : eyes) eye.setScaleY(blink);
        if (head != null) {
            head.setRotX(head.getRotX() + .035f * breath - .23f * hurt);
            head.setRotY(head.getRotY() + MathHelper.sin(time * 1.67f) * .075f * (1 - moving));
        }
        if (!feral && torso != null) torso.setRotX(torso.getRotX() + .021f * breath - .18f * hurt);
        if (archer) {
            FallenBow.aim(head, torso, left, right, attack, skill, weight);
        } else if (attack >= 0 && hit == null && right != null && left != null && torso != null) {
            // Upright forms without a dedicated attack use a shoulder wind-up, strike and follow-through.
            float pull = MathHelper.sin(MathHelper.clamp(attack / .32f, 0, 1) * MathHelper.PI);
            float reach = MathHelper.sin(MathHelper.clamp((attack - .16f) / .84f, 0, 1) * MathHelper.PI);
            float turn = .42f * pull - .46f * reach;
            right.setRotX(right.getRotX() + .72f * pull - 1.65f * reach);
            right.setRotZ(right.getRotZ() + .48f * pull + .23f * reach);
            left.setRotX(left.getRotX() - (skill ? 1.6f : -.45f) * reach - .42f * pull);
            left.setRotZ(left.getRotZ() - .24f * reach);
            right.setPosZ(right.getPosZ() + turn * 5);
            left.setPosZ(left.getPosZ() - turn * 5);
            torso.setRotY(torso.getRotY() + turn);
            torso.setRotX(torso.getRotX() + .16f * reach);
            if (head != null) head.setRotX(head.getRotX() + .12f * reach);
        }
    }

    private static float angle(float weight, float from, float to) {
        return from + MathHelper.wrapDegrees((to - from) * MathHelper.DEGREES_PER_RADIAN) * MathHelper.RADIANS_PER_DEGREE * weight;
    }

    private void sample(Sampler player, Joint j, float weight) {
        // Use PAL's own axis interpolation without boxing six floats into vectors.
        var target = new PlayerAnimBone(j.part);
        target.positionX = j.pivotX;
        target.positionY = j.pivotY;
        var part = player.get3DTransform(target);
        float x = part.positionX, y = part.positionY, z = part.positionZ;
        float pitch = part.rotX, yaw = part.rotY, roll = part.rotZ;
        if (weight == 1) {
            pose[0] = x; pose[1] = y; pose[2] = z;
            pose[3] = pitch; pose[4] = yaw; pose[5] = roll;
        } else {
            pose[0] = MathHelper.lerp(weight, pose[0], x);
            pose[1] = MathHelper.lerp(weight, pose[1], y);
            pose[2] = MathHelper.lerp(weight, pose[2], z);
            pose[3] = angle(weight, pose[3], pitch);
            pose[4] = angle(weight, pose[4], yaw);
            pose[5] = angle(weight, pose[5], roll);
        }
    }
}
