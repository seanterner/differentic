/*
 * Copyright (C) 2008-2009, Johannes E. Schindelin <johannes.schindelin@gmx.de>
 * Copyright (C) 2009, Johannes Schindelin <johannes.schindelin@gmx.de> and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 *
 * Modified for Differentic: a copy of org.eclipse.jgit.diff.MyersDiff from JGit
 * 7.8.1.202611041320-r with work and memory accounting added. The algorithm is
 * unchanged. Every change is marked "Differentic:". Resync this copy when the
 * JGit version changes.
 */

package com.arthenica.differentic.diff;

import org.eclipse.jgit.diff.Edit;
import org.eclipse.jgit.diff.EditList;
import org.eclipse.jgit.diff.HashedSequence;
import org.eclipse.jgit.diff.HashedSequenceComparator;
import org.eclipse.jgit.diff.LowLevelDiffAlgorithm;
import org.eclipse.jgit.diff.Sequence;
import org.eclipse.jgit.errors.DiffInterruptedException;
import org.eclipse.jgit.util.IntList;
import org.eclipse.jgit.util.LongList;

/**
 * JGit's linear-space Myers diff with an enforced {@link DiffBudget}.
 *
 * <p>Work is one unit per diagonal visit plus one per token comparison inside the Myers core.
 * Memory is 12 bytes per high-water frontier entry across the forward and backward paths (a 4-byte
 * {@code x} and an 8-byte snake) plus {@value #EDIT_BYTES} bytes per emitted edit. Both are checked
 * as they grow, and the run aborts with {@link BudgetExceededException} at the first count above its
 * limit. Common prefix and suffix trimming and edit normalisation stay in JGit's
 * {@code DiffAlgorithm.diff} and are not counted.
 *
 * <p>An instance holds the budget of one run. Create a new instance for each diff.
 */
final class BudgetedMyersDiff extends LowLevelDiffAlgorithm {

    /** Differentic: bytes per frontier entry (int x plus long snake). */
    static final long FRONTIER_ENTRY_BYTES = 12;

    /** Differentic: estimated bytes per emitted {@link Edit}, including its list slot. */
    static final long EDIT_BYTES = 40;

    private final DiffBudget budget;

    BudgetedMyersDiff(DiffBudget budget) {
        this.budget = budget;
    }

    @Override
    public <S extends Sequence> void diffNonCommon(
            EditList edits, HashedSequenceComparator<S> cmp, HashedSequence<S> a, HashedSequence<S> b, Edit region) {
        new Run<>(edits, cmp, a, b, budget).calculateEdits(region);
    }

    private static final class Run<S extends Sequence> {

        private final EditList edits;
        private final HashedSequenceComparator<S> cmp;
        private final HashedSequence<S> a;
        private final HashedSequence<S> b;
        // Differentic: accounting state.
        private final DiffBudget budget;
        private int forwardHighWater;
        private int backwardHighWater;

        private final MiddleEdit middle = new MiddleEdit();

        Run(EditList edits, HashedSequenceComparator<S> cmp, HashedSequence<S> a, HashedSequence<S> b, DiffBudget budget) {
            this.edits = edits;
            this.cmp = cmp;
            this.a = a;
            this.b = b;
            this.budget = budget;
        }

        // Differentic: current memory estimate, checked on every growth.
        private void checkMemory() {
            budget.memory(FRONTIER_ENTRY_BYTES * ((long) forwardHighWater + backwardHighWater)
                    + EDIT_BYTES * edits.size());
        }

        private void calculateEdits(Edit r) {
            middle.initialize(r.getBeginA(), r.getEndA(), r.getBeginB(), r.getEndB());
            if (middle.beginA >= middle.endA && middle.beginB >= middle.endB) {
                return;
            }
            calculateEdits(middle.beginA, middle.endA, middle.beginB, middle.endB);
        }

        private void calculateEdits(int beginA, int endA, int beginB, int endB) {
            Edit edit = middle.calculate(beginA, endA, beginB, endB);

            if (beginA < edit.getBeginA() || beginB < edit.getBeginB()) {
                int k = edit.getBeginB() - edit.getBeginA();
                int x = middle.backward.snake(k, edit.getBeginA());
                calculateEdits(beginA, x, beginB, k + x);
            }

            if (edit.getType() != Edit.Type.EMPTY) {
                edits.add(edits.size(), edit);
                checkMemory(); // Differentic
            }

            // after middle
            if (endA > edit.getEndA() || endB > edit.getEndB()) {
                int k = edit.getEndB() - edit.getEndA();
                int x = middle.forward.snake(k, edit.getEndA());
                calculateEdits(x, endA, k + x, endB);
            }
        }

        private final class MiddleEdit {

            void initialize(int beginA, int endA, int beginB, int endB) {
                this.beginA = beginA;
                this.endA = endA;
                this.beginB = beginB;
                this.endB = endB;

                // strip common parts on either end
                int k = beginB - beginA;
                this.beginA = forward.snake(k, beginA);
                this.beginB = k + this.beginA;

                k = endB - endA;
                this.endA = backward.snake(k, endA);
                this.endB = k + this.endA;
            }

            Edit calculate(int beginA, int endA, int beginB, int endB) {
                if (beginA == endA || beginB == endB) {
                    return new Edit(beginA, endA, beginB, endB);
                }
                this.beginA = beginA;
                this.endA = endA;
                this.beginB = beginB;
                this.endB = endB;

                int minK = beginB - endA;
                int maxK = endB - beginA;

                forward.initialize(beginB - beginA, beginA, minK, maxK);
                backward.initialize(endB - endA, endA, minK, maxK);

                for (int d = 1; ; d++) {
                    if (forward.calculate(d) || backward.calculate(d)) {
                        return edit;
                    }
                }
            }

            final EditPaths forward = new ForwardEditPaths();
            final EditPaths backward = new BackwardEditPaths();

            /* Some variables which are shared between methods */
            int beginA;
            int endA;
            int beginB;
            int endB;
            Edit edit;

            abstract class EditPaths {
                private final IntList x = new IntList();
                private final LongList snake = new LongList();
                int beginK;
                int endK;
                int middleK;
                int prevBeginK;
                int prevEndK;
                /* if we hit one end early, no need to look further */
                int minK;
                int maxK;

                final int getIndex(int d, int k) {
                    if (((d + k - middleK) % 2) != 0) {
                        // Differentic: plain message instead of JGit's internal JGitText.
                        throw new IllegalStateException("Unexpected odd result: d=" + d + " k=" + k + " middleK=" + middleK);
                    }
                    return (d + k - middleK) / 2;
                }

                final int getX(int d, int k) {
                    if (k < beginK || k > endK) {
                        throw new IllegalStateException("k " + k + " not in " + beginK + " - " + endK);
                    }
                    return x.get(getIndex(d, k));
                }

                final long getSnake(int d, int k) {
                    if (k < beginK || k > endK) {
                        throw new IllegalStateException("k " + k + " not in " + beginK + " - " + endK);
                    }
                    return snake.get(getIndex(d, k));
                }

                private int forceKIntoRange(int k) {
                    /* if k is odd, so must be the result */
                    if (k < minK) {
                        return minK + ((k ^ minK) & 1);
                    } else if (k > maxK) {
                        return maxK - ((k ^ maxK) & 1);
                    }
                    return k;
                }

                void initialize(int k, int x, int minK, int maxK) {
                    this.minK = minK;
                    this.maxK = maxK;
                    beginK = endK = middleK = k;
                    this.x.clear();
                    this.x.add(x);
                    snake.clear();
                    snake.add(newSnake(k, x));
                    recordGrowth(); // Differentic
                }

                abstract int snake(int k, int x);

                abstract int getLeft(int x);

                abstract int getRight(int x);

                abstract boolean isBetter(int left, int right);

                abstract void adjustMinMaxK(int k, int x);

                abstract boolean meets(int d, int k, int x, long snake);

                // Differentic: high-water accounting of this path's frontier.
                abstract void recordGrowth();

                final int frontierSize() {
                    return x.size();
                }

                final long newSnake(int k, int x) {
                    long y = (long) k + x;
                    long ret = ((long) x) << 32;
                    return ret | y;
                }

                final int snake2x(long snake) {
                    return (int) (snake >>> 32);
                }

                final int snake2y(long snake) {
                    return (int) snake;
                }

                final boolean makeEdit(long snake1, long snake2) {
                    int x1 = snake2x(snake1);
                    int x2 = snake2x(snake2);
                    int y1 = snake2y(snake1);
                    int y2 = snake2y(snake2);
                    /*
                     * Check for incompatible partial edit paths:
                     * when there are ambiguities, we might have
                     * hit incompatible (i.e. non-overlapping)
                     * forward/backward paths.
                     *
                     * In that case, just pretend that we have
                     * an empty edit at the end of one snake; this
                     * will force a decision which path to take
                     * in the next recursion step.
                     */
                    if (x1 > x2 || y1 > y2) {
                        x1 = x2;
                        y1 = y2;
                    }
                    edit = new Edit(x1, x2, y1, y2);
                    return true;
                }

                boolean calculate(int d) {
                    prevBeginK = beginK;
                    prevEndK = endK;
                    beginK = forceKIntoRange(middleK - d);
                    endK = forceKIntoRange(middleK + d);
                    // go backwards so that we can avoid temp vars
                    for (int k = endK; k >= beginK; k -= 2) {
                        if (Thread.interrupted()) {
                            throw new DiffInterruptedException();
                        }
                        budget.addWork(1); // Differentic: one unit per diagonal visit
                        int left = -1;
                        int right = -1;
                        long leftSnake = -1L;
                        long rightSnake = -1L;
                        if (k > prevBeginK) {
                            int i = getIndex(d - 1, k - 1);
                            left = x.get(i);
                            int end = snake(k - 1, left);
                            leftSnake = left != end ? newSnake(k - 1, end) : snake.get(i);
                            if (meets(d, k - 1, end, leftSnake)) {
                                return true;
                            }
                            left = getLeft(end);
                        }
                        if (k < prevEndK) {
                            int i = getIndex(d - 1, k + 1);
                            right = x.get(i);
                            int end = snake(k + 1, right);
                            rightSnake = right != end ? newSnake(k + 1, end) : snake.get(i);
                            if (meets(d, k + 1, end, rightSnake)) {
                                return true;
                            }
                            right = getRight(end);
                        }
                        int newX;
                        long newSnake;
                        if (k >= prevEndK || (k > prevBeginK && isBetter(left, right))) {
                            newX = left;
                            newSnake = leftSnake;
                        } else {
                            newX = right;
                            newSnake = rightSnake;
                        }
                        if (meets(d, k, newX, newSnake)) {
                            return true;
                        }
                        adjustMinMaxK(k, newX);
                        int i = getIndex(d, k);
                        boolean grows = i == x.size(); // Differentic
                        x.set(i, newX);
                        snake.set(i, newSnake);
                        if (grows) {
                            recordGrowth(); // Differentic
                        }
                    }
                    return false;
                }
            }

            final class ForwardEditPaths extends EditPaths {

                @Override
                int snake(int k, int x) {
                    for (; x < endA && k + x < endB; x++) {
                        budget.addWork(1); // Differentic: one unit per token comparison
                        if (!cmp.equals(a, x, b, k + x)) {
                            break;
                        }
                    }
                    return x;
                }

                @Override
                int getLeft(int x) {
                    return x;
                }

                @Override
                int getRight(int x) {
                    return x + 1;
                }

                @Override
                boolean isBetter(int left, int right) {
                    return left > right;
                }

                @Override
                void adjustMinMaxK(int k, int x) {
                    if (x >= endA || k + x >= endB) {
                        if (k > backward.middleK) {
                            maxK = k;
                        } else {
                            minK = k;
                        }
                    }
                }

                @Override
                boolean meets(int d, int k, int x, long snake) {
                    if (k < backward.beginK || k > backward.endK) {
                        return false;
                    }
                    if (((d - 1 + k - backward.middleK) % 2) != 0) {
                        return false;
                    }
                    if (x < backward.getX(d - 1, k)) {
                        return false;
                    }
                    makeEdit(snake, backward.getSnake(d - 1, k));
                    return true;
                }

                @Override
                void recordGrowth() {
                    if (frontierSize() > forwardHighWater) {
                        forwardHighWater = frontierSize();
                        checkMemory();
                    }
                }
            }

            final class BackwardEditPaths extends EditPaths {

                @Override
                int snake(int k, int x) {
                    for (; x > beginA && k + x > beginB; x--) {
                        budget.addWork(1); // Differentic: one unit per token comparison
                        if (!cmp.equals(a, x - 1, b, k + x - 1)) {
                            break;
                        }
                    }
                    return x;
                }

                @Override
                int getLeft(int x) {
                    return x - 1;
                }

                @Override
                int getRight(int x) {
                    return x;
                }

                @Override
                boolean isBetter(int left, int right) {
                    return left < right;
                }

                @Override
                void adjustMinMaxK(int k, int x) {
                    if (x <= beginA || k + x <= beginB) {
                        if (k > forward.middleK) {
                            maxK = k;
                        } else {
                            minK = k;
                        }
                    }
                }

                @Override
                boolean meets(int d, int k, int x, long snake) {
                    if (k < forward.beginK || k > forward.endK) {
                        return false;
                    }
                    if (((d + k - forward.middleK) % 2) != 0) {
                        return false;
                    }
                    if (x > forward.getX(d, k)) {
                        return false;
                    }
                    makeEdit(forward.getSnake(d, k), snake);
                    return true;
                }

                @Override
                void recordGrowth() {
                    if (frontierSize() > backwardHighWater) {
                        backwardHighWater = frontierSize();
                        checkMemory();
                    }
                }
            }
        }
    }
}
